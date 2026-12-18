"""PABox Device Lab: local check, timed ADB runs and offline analysis. Python 3.10+."""
import argparse
import dataclasses
import datetime as dt
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zipfile

HERE = Path(__file__).resolve().parent
KIT = HERE if (HERE / "PABox-HuskStart.apk").exists() else HERE.parents[1] / "_device-lab"
SDK = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", "D:/SDK")))
ADB = shutil.which("adb") or str(SDK / "platform-tools/adb.exe")
CLI = shutil.which("android") or "android"
LAB = "com.youfeng.pabox.lab"
GAME = "com.youfeng.pabox.labgame"
MAIN = "com.youfeng.pabox.LauncherActivity"
SIZES = {"HuskStart": 100000, "Probe": 10000000, "Loader": 20000000, "GameLab": 400000000}
SAFETY = 12  # reserve time for the final log read
ELF_ALIGNMENT = "ELF load command address/offset not page-aligned"
LABELS = {
    "OK": "检查通过",
    "PROOT_DENIED": "旧版 PRoot 的 ptrace 被拒绝，X11 无法启动",
    "ABI_MISMATCH": "ARM64 预加载库与宿主加载器架构不符",
    "ELF_PAGE_ALIGNMENT": "ELF 段未按系统页大小对齐，请核对设备页大小和报错组件的版本",
    "HUSK_FAILED": "Husk 子进程未通过，检查 runtime.log",
    "X11_FAILED": "X11 未就绪，检查 x.log",
    "EARLY_ILL": "X11 连接前非法指令或退出 132，进程位置待查",
    "SIGSEGV_AFTER_UUID": "加载记录停在 libuuid，尚未见 libsndio，进程发生段错误",
    "SNDIO_LOADING_SEGV": "SDL 依赖 libsndio 的加载开始后出现段错误，未看到加载完成标记",
    "WORKER_SEGV": "游戏运行进程段错误，需结合最后加载标记和堆栈判断",
    "WORKER_ILL": "运行进程异常退出 132，检查指令集和崩溃栈",
    "WORKER_FAILED": "运行进程失败，未确认与 vivo 同一位置",
    "DEADLINE": "达到时间上限，停止追加测试",
    "INCONCLUSIVE": "证据不足，不能认定成功或复现",
    "FRAME": "首帧已送达，不代表后续游戏稳定性",
    "WRONG_TARGET": "未找到预期设备或不是原生 ARM64",
    "TRANSFER_LIMIT": "剩余预算不足以传输完整包并保留启动时间",
    "DEVICE_IO": "设备连接、安装或日志读取失败",
    "UNKNOWN": "未识别的故障",
}


class LabError(Exception):
    pass


class Deadline(LabError):
    pass



def cli_environment():
    env = os.environ.copy()
    if os.name != "nt":
        return env
    # Some Windows launchers cannot extract JNA into TEMP. Load the DLL from the installed
    # Android CLI bundle, leaving the system PATH, global Java options and login store unchanged.
    import tempfile
    import atexit
    bundles = Path.home() / ".android/cli/bundles"
    jars = sorted(bundles.glob("*/main.jar"), key=lambda f: f.stat().st_mtime, reverse=True)
    if not jars:
        return env
    with zipfile.ZipFile(jars[0]) as archive:
        name = "com/sun/jna/win32-x86-64/jnidispatch.dll"
        if name not in archive.namelist() or os.environ.get("PROCESSOR_ARCHITECTURE", "").upper() != "AMD64":
            return env
        raw = archive.read(name)
    temporary = tempfile.TemporaryDirectory(prefix="pabox-jna-", ignore_cleanup_errors=True)
    atexit.register(temporary.cleanup)
    directory = Path(temporary.name)
    (directory / "jnidispatch.dll").write_bytes(raw)
    previous = env.get("JAVA_TOOL_OPTIONS", "")
    env["JAVA_TOOL_OPTIONS"] = (previous + ' "-Djna.boot.library.path=' +
                                directory.as_posix() + '" -Djna.nounpack=true').strip()
    return env


def billing_disabled(table, project):
    return bool(re.search(r"(?m)^[ \t]*" + re.escape(project)
                          + r"[ \t]+Yes[ \t]+Yes[ \t]+No[ \t]*$", table))


_CLI_ENV = None


def cli_env():
    global _CLI_ENV
    if _CLI_ENV is None:
        _CLI_ENV = cli_environment()
    return _CLI_ENV


def command(args, timeout=25, check=True, stdin=None):
    try:
        p = subprocess.run([str(x) for x in args], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                           input=stdin, timeout=timeout, env=cli_env() if args[0] == CLI else None,
                           creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    except subprocess.TimeoutExpired as e:
        raise Deadline(f"{Path(args[0]).name} command timed out after {timeout:.0f}s") from e
    text = p.stdout.decode("utf-8", "replace").replace("\r", "")
    if check and p.returncode:
        raise LabError(f"{Path(args[0]).name} returned {p.returncode}: {scrub(text[-450:])}")
    return text


def scrub(text):
    text = re.sub(r"\x1b\[[0-9;]*m", "", text)
    text = re.sub(r"(?i)https?://\S+|[\w.\-]+@[\w.\-]+\.[A-Za-z]{2,}\b|(?<![\da-z])[0-9]{15,20}\b", "[redacted]", text)
    text = re.sub(r"(?:/(?:data|sdcard|storage|home|mnt|tmp)/)[^\s\"()]*?/([^/\s\"()]+)(?=[\s\"()]|$)", r"…/\1", text)
    return text


SAFE_GAME = re.compile(
    r"LAB_(?:IO|ELF|SIGNAL|TLS_UUID_OK|GAME_ENTRY_READY|GUEST_ENTRY|ASOUND_OK)|"
    r"NativeBT|EmulatedBT|(?:SIGSEGV|SIGBUS|SIGILL|SIGABRT|SIGFPE) (?:@|pc=)|"
    r"Using (?:emulated|native\(wrapped\))|Resolving symbol|Calling Init|Done Init|All Init Done|"
    r"Applying [0-9]+ .*Relocation|Refreshing .*TLS|Loading needed|[Rr]elocating symbols|"
    r"^WindowManagerSDL2 :: Main|^PABox AOT|First (?:nonblack|Vulkan) GPU frame|"
    r"^OpenGL (?:Renderer|Vendor|Version)|Could not connect to the GPU|Could not load the selected renderer|"
    rf"error (?:loading|initializing)|undefined symbol|symbol lookup error|{re.escape(ELF_ALIGNMENT)}|"
    r"^LAB |^INSTRUMENTATION_(?:STATUS|RESULT|CODE)|^LAB_HUSK_OK|^LAB_X11_OK|^stage=|"
    r"^boot_s=|^epoch_s=|^failure=|^game=|^desktop=|^exitCode=|^touchPatch=|"
    r"^proot (?:error|info)|ptrace\(TRACEME\)|Illegal instruction|Segmentation fault|"
    r"CANNOT LINK EXECUTABLE|is for EM_|exec format error|^Launching |^Fatal server error|"
    r"startup stage=|startup failed type=|Steam runtime exited with status|^===|"
    r"^#\d+ pc|^signal [0-9]|^Abort message:|^native crash|^android +:|^gpu +:|^soc +:|^device +:",
    re.IGNORECASE,
)
PRIVATE = re.compile(r"password|auth(?:orization)?[=:]|sessionid|cookie|token[=:]|loginusers|STEAM_\d+:|PRIVATE KEY|^R[A-Z0-9]{2}:0x", re.I)



def clean_crash(text, package, since=0):
    """Keep frames only when debuggerd identified the isolated lab app's executable."""
    current = set()
    result = []
    for line in text.splitlines():
        epoch = re.match(r"^\s*(\d{10})\.\d+", line)
        if since and (not epoch or int(epoch[1]) < since):
            continue
        m = re.search(r"\b(\d+)\s+\d+\s+F\s+DEBUG\s*:\s*(.*)", line)
        if not m:
            continue
        pid, info = m.groups()
        if info.startswith("Cmdline:"):
            current.discard(pid)
            if re.search(r"(?<![\w.])" + re.escape(package) + r"(?![\w.])", info):
                current.add(pid)
            continue
        if pid not in current:
            continue
        signal = re.search(r"^signal (\d+) \((SIG[A-Z]+)\), code (-?\d+).*fault addr (0x[0-9a-fA-F]+|[-]+)", info)
        frame = re.match(r"^#(\d+)\s+pc\s+([0-9a-fA-F]+)\s+(\S+)", info)
        if signal:
            result.append(f"signal {signal[1]} ({signal[2]}) code={signal[3]} fault={signal[4]}")
        if frame:
            module = frame[3].split("/")[-1]
            if not re.fullmatch(r"[a-zA-Z0-9_+.-]{1,100}", module):
                module = "anonymous"
            result.append(f"#{frame[1]} pc {frame[2]} {module}")
    return "\n".join(result[:96])


def select_log(text):
    return "\n".join(scrub(line[:750]) for line in text.splitlines()
                     if SAFE_GAME.search(line) and not PRIVATE.search(line))


def classify(log, stage="session"):
    # Classify observations, never attribute a crash to the last printed library.
    if ELF_ALIGNMENT in log:
        return "ELF_PAGE_ALIGNMENT"
    if "ptrace(TRACEME)" in log and "Operation not permitted" in log:
        return "PROOT_DENIED"
    if re.search(r"is for EM_AARCH64 .*instead of EM_X86_64|Exec format error", log, re.I):
        return "ABI_MISMATCH"
    if "containerExit=132" in log or ("Illegal instruction" in log and "x11-connected" not in log
                                      and "worker" not in log):
        return "EARLY_ILL"
    if "failure=x11-start" in log or "containerExit=21" in log:
        return "X11_FAILED"
    if re.search(r"LAB runtime exit=(?!0\b)\d+", log):
        return "HUSK_FAILED"
    if re.search(r"LAB x11 exit=(?!0\b)\d+", log):
        return "X11_FAILED"
    sig = re.search(r"(?:workerExit=|LAB worker exit=)139\b|Segmentation fault", log)
    if sig:
        begin = log.rfind("LAB_ELF library begin libsndio.so")
        if begin >= 0 and not re.search(r"LAB_ELF library (?:end|miss) libsndio\.so", log[begin:]):
            return "SNDIO_LOADING_SEGV"
        uuid = log.rfind("libuuid.so.1")
        if uuid >= 0 and not re.search(r"libsndio\.so|WindowManagerSDL2|PABox AOT active|LAB_GAME_ENTRY_READY|LAB_GUEST_ENTRY|First nonblack", log[uuid:]):
            return "SIGSEGV_AFTER_UUID"
        return "WORKER_SEGV"
    if re.search(r"(?:workerExit=|LAB worker exit=)132\b", log):
        return "WORKER_ILL"
    if re.search(r"LAB worker exit=(?!0\b)\d+|LAB finished=failed|LAB error=|outcome=game-failed|failure=|startup failed type=", log):
        return "WORKER_FAILED"
    if re.search(r"First (?:nonblack|Vulkan) GPU frame delivered to Android|frameMarker=present|visible=true game=true gpu=true", log):
        return "FRAME"
    if stage == "runtime" and "LAB_HUSK_OK" in log and "LAB runtime exit=0" in log:
        return "OK"
    if "LAB worker exit=0" in log:
        if stage.startswith("loader") and "LAB_GAME_ENTRY_READY" in log:
            return "OK"
        if not stage.startswith("loader") and "LAB_ASOUND_OK" in log and "LAB_TLS_UUID_OK" in log:
            if stage != "base" or "LAB_X11_OK" in log:
                return "OK"
    return "INCONCLUSIVE"


def zip_report(path):
    groups = {}
    with zipfile.ZipFile(path) as z:
        if len(z.infolist()) > 2000:
            raise LabError("Unexpected archive size")
        prefix = re.compile(r"^(live/\d+|history/session-\d+)/(runtime|startup|x|launch|game|husk|steam|webhelper)\.log$")
        for f in z.infolist():
            m = prefix.fullmatch(f.filename)
            if not m:
                continue
            if f.file_size > 32 * 1024 * 1024:
                raise LabError("Log too large for offline reader")
            # Read only known log entries. Never extract arbitrary paths or execute log text.
            body = z.read(f).decode("utf-8", "replace")
            if m.group(2) in {"steam", "webhelper"}:
                # Only the loader verdict is relevant here. Never mix browser logs with game crashes.
                if ELF_ALIGNMENT not in body:
                    continue
                body = ELF_ALIGNMENT
            groups.setdefault(m.group(1), []).append(select_log(body))
    rows = []
    for name, logs in sorted(groups.items()):
        text = "\n".join(logs)
        status = classify(text)
        rows.append((name, status))
        print(name, status, LABELS[status])
    if not rows:
        raise LabError("No supported session records in this ZIP")
    return rows


def kit_files(depth):
    if depth == "game-only":
        return ["GameLab"]
    names = ["HuskStart"]
    if depth != "runtime":
        names += ["Probe" if depth == "probe" else "Loader"]
    if depth == "game":
        names.append("GameLab")
    return names


def apk(name):
    return KIT / ("PABox-" + name + ".apk")


def check_files(depth, detail=True):
    for name in kit_files(depth):
        target = apk(name)
        if not target.is_file() or target.stat().st_size < SIZES[name]:
            raise LabError(f"Missing or incomplete build: {target.name}")
        with zipfile.ZipFile(target) as z:
            entries = set(z.namelist())
            needed = {"AndroidManifest.xml", "classes.dex", "lib/arm64-v8a/libpabox_husk.so"}
            if name == "GameLab":
                needed.update(["assets/steam-game/game.tar.zst.part", "lib/arm64-v8a/libpabox_box64_lab.so"])
                if GAME.encode("utf-16le") not in z.read("AndroidManifest.xml"):
                    raise LabError("Unexpected application ID")
            else:
                needed.add("assets/lab.zip")
                if name == "Loader":
                    needed.add("lib/arm64-v8a/libpabox_box64_loader.so")
            if not needed.issubset(entries):
                raise LabError(f"{target.name} missing required component")
        if detail:
            print(f"{target.name}: {target.stat().st_size / 1048576:.2f} MiB")
    if not shutil.which(ADB):
        raise LabError("Android platform-tools missing")


@dataclasses.dataclass
class Step:
    name: str
    state: str
    elapsed: float
    evidence: str
    variant: str


def connected():
    return {line.split()[0] for line in command([ADB, "devices"]).splitlines()
            if len(line.split()) >= 2 and line.split()[1] == "device"}


def identity(text):
    fields = {}
    for line in text.splitlines():
        k, sep, v = line.partition("=")
        if sep and k in ("device", "maker", "model", "api", "abi", "soc", "hardware", "pagesize", "release"):
            fields[k] = v.strip()[:85]
    return fields


DEVICE_INFO = ("for p in device:ro.product.device maker:ro.product.manufacturer model:ro.product.model "
               "api:ro.build.version.sdk abi:ro.product.cpu.abi soc:ro.soc.model hardware:ro.hardware "
               "release:ro.build.version.release; do echo ${p%:*}=$(getprop ${p#*:}); done; "
               "echo pagesize=$(getconf PAGE_SIZE); df -k /data | tail -n1")


def shorten_log(text):
    rows = select_log(text).splitlines()
    if len(rows) < 1500:
        return "\n".join(rows)
    relevant = [s for s in rows if re.search(r"LAB_|NativeBT|EmulatedBT|SIG[A-Z]|stage=|phase=|Using (?:native|emulated)", s)]
    return "\n".join(relevant[:800] + rows[-700:])


def lab_tap(xml):
    # Never blindly tap a coordinate. Only touch a play action or dismiss a known diagnostics dialog.
    start = xml.find("<?xml")
    if start < 0:
        return None
    try:
        root = ET.fromstring(xml[start:xml.index("</hierarchy>", start) + len("</hierarchy>")])
    except (ET.ParseError, ValueError):
        return None
    items = [n.attrib for n in root.iter("node") if n.attrib.get("package") == GAME]
    titles = [n.get("text") for n in items]
    button = {"开始游戏", "Play"}
    if any(s in titles for s in ("运行环境异常", "分享完整日志", "Share logs", "Upload logs", "上传日志")):
        button = {"取消", "Cancel"}
    for node in items:
        if node.get("text") not in button or node.get("enabled") == "false":
            continue
        vals = [int(v) for v in re.findall(r"\d+", node.get("bounds", ""))]
        if len(vals) == 4 and vals[2] > vals[0] and vals[3] > vals[1]:
            return node["text"], (vals[0] + vals[2]) // 2, (vals[1] + vals[3]) // 2
    return None


class Runner:
    def __init__(self, serial, out, deadline, allow_emulator=False):
        self.serial, self.out, self.deadline = serial, out, deadline
        self.allow_emulator = allow_emulator
        self.steps = []
        self.last_rate = 0
        self.recent = set()
        self.out.mkdir(exist_ok=True, parents=True)

    @property
    def remaining(self):
        return self.deadline - time.monotonic()

    def adb(self, *args, timeout=22, check=True):
        limit = min(self.remaining, timeout)
        if limit < 1:
            raise Deadline("Local stop time reached")
        return command([ADB, "-s", self.serial, *args], limit, check)

    def shell(self, text, timeout=22, check=True):
        return self.adb("shell", text, timeout=timeout, check=check)

    def device(self, model=None):
        raw = self.shell(DEVICE_INFO)
        props = identity(raw)
        print("Device:", props, flush=True)
        (self.out / "device.json").write_text(json.dumps(props, indent=2), encoding="utf-8")
        if not props.get("api", "").isdigit() or int(props["api"]) < 30:
            raise LabError("Android API 30+ required")
        if props.get("abi") != "arm64-v8a" and not self.allow_emulator:
            raise LabError("Requires native ARM64. The host translator would invalidate this test.")
        if model:
            expected, api = model.split("/")
            if props["api"] != api or props.get("device", "").lower() != expected.lower():
                raise LabError("Device codename/API mismatch, no APK sent")

    def install(self, tag):
        package = GAME if tag == "GameLab" else LAB
        size = apk(tag).stat().st_size
        reserve = 104 if package == GAME else (12 if tag == "HuskStart" else 35)
        available = self.remaining - reserve - SAFETY
        if available < 5:
            raise Deadline("Insufficient time for next install")
        if package == GAME and self.last_rate and size / self.last_rate > available:
            return False
        start = time.monotonic()
        print(f"Installing {tag} ({size/1048576:.2f} MiB), remaining {self.remaining:.0f}s", flush=True)
        result = self.adb("install", "--no-incremental", "-r", "-t", str(apk(tag)), timeout=available)
        elapsed = time.monotonic() - start
        if "Success" not in result:
            raise LabError(f"Failed to install {tag}: {scrub(result[-180:])}")
        if size > 20 * 1024 * 1024:
            self.last_rate = size / max(elapsed, 0.01)
        self.recent.add(package)
        print(f"Installed {tag} in {elapsed:.1f}s", flush=True)
        return True

    def record(self, name, started, text, variant, state=None):
        status = state or classify(text, name)
        if status in {"WORKER_SEGV", "WORKER_ILL", "SIGSEGV_AFTER_UUID", "SNDIO_LOADING_SEGV", "EARLY_ILL", "WORKER_FAILED"}:
            # Limit to the new crash interval and the exact package named by debuggerd.
            marker = re.search(r"LAB_TIME=(\d{10})", text)
            if marker and self.remaining > 5:
                try:
                    raw = self.adb("logcat", "-d", "-b", "crash", "-t", "360", "-v", "epoch", timeout=5, check=False)
                    private = GAME if name.startswith("game-") else LAB
                    text += "\n" + clean_crash(raw, private, int(marker[1]))
                except LabError:
                    pass
        fn = f"{len(self.steps)+1:02d}-{name}.log"
        (self.out / fn).write_text(shorten_log(text) + "\n", encoding="utf-8")
        step = Step(name, status, round(time.monotonic() - started, 1), fn, variant)
        self.steps.append(step)
        (self.out / "steps.json").write_text(
            json.dumps([dataclasses.asdict(s) for s in self.steps], indent=2), encoding="utf-8")
        print(f"{name} -> {status}, {step.elapsed}s", flush=True)
        return status

    def probe(self, mode):
        start = time.monotonic()
        text = self.shell(f"echo LAB_TIME=$(date +%s); am instrument -w -r -e mode {mode} {LAB}/.BootProbe",
                          timeout=85 if mode != "runtime" else 32)
        paths = {
            "runtime": "runtime.log",
            "base": "runtime.log x11.log runtime/session/x.log runtime/session/husk.log runtime/session/startup.log worker.log",
        }.get(mode, "worker.log")
        text += "\n" + self.shell(
            f"""run-as {LAB} sh -c 'cd files/lab || exit 1; for f in {paths}; do """
            """if [ -f "$f" ]; then echo "=== $f"; tail -n 950 "$f"; fi; done'""", check=False)
        variant = "loader" if mode.startswith("loader") else "base"
        if "run-as:" in text or "INSTRUMENTATION_FAILED" in text:
            return self.record(mode, start, text, variant, "DEVICE_IO")
        return self.record(mode, start, text, variant)

    def play(self):
        self.shell(f"am start -W -n {GAME}/{MAIN}", timeout=34)
        for unused in range(5):
            path = f"/data/local/tmp/pabox-ui-{os.getpid()}.xml"
            xml = self.shell(f"uiautomator dump {path} >/dev/null && cat {path} && rm -f {path}",
                             check=False, timeout=18)
            target = lab_tap(xml)
            if target:
                title, x, y = target
                focus = self.shell("dumpsys window | grep mCurrentFocus", check=False)
                if GAME not in focus:
                    raise LabError("Lab app lost foreground; no input sent")
                self.shell(f"input tap {x} {y}")
                if title in {"开始游戏", "Play"}:
                    return
            time.sleep(0.7)
        raise LabError("No verified local Play action, not tapping Steam or other apps")

    def game_logs(self, tail=False):
        # Read only lab app files and a bounded subset of launcher.log. Never export device logcat.
        amount = 35 if tail else 1150
        # Read the link owned by the active Husk session, never a prior run's directory.
        query = ("cd files/steam-runtime/tmp 2>/dev/null || exit 0; [ -f .pabox-session ] || exit 0; "
                 "for f in startup.log runtime.log x.log husk.log launch.log game.log; do "
                 "if [ -f \"$f\" ];then echo ===$f; "
                 f"tail -n {amount} \"$f\"; fi;done")
        return self.shell(f"run-as {GAME} sh -c '{query}'", check=False)

    def game(self, mode):
        start = time.monotonic()
        stamp = self.shell(f"echo LAB_TIME=$(date +%s); am force-stop {GAME}")
        self.shell(f"run-as {GAME} sh -c 'mkdir -p files && echo {mode} > files/lab-mode'")
        self.play()
        end = min(self.deadline - SAFETY, time.monotonic() + (180 if mode == "base" else 100))
        current = ""
        progress = ""
        while time.monotonic() < end:
            time.sleep(1.3)
            current = self.game_logs(tail=True)
            if "run-as:" in current:
                raise LabError("ADB cannot read diagnostic package")
            events = re.findall(r"(?:stage|phase)=([\w-]+)", current)
            if events and events[-1] != progress:
                progress = events[-1]
                print("Game:", progress, flush=True)
            if classify(current) != "INCONCLUSIVE":
                break
            if not current.strip() and time.monotonic() - start > 10:
                failure = self.shell(
                    f"""run-as {GAME} sh -c 'tail -n 35 files/launcher.log'""", check=False)
                if "startup failed type=" in failure:
                    break
        full = self.game_logs()
        if "stage=" not in full:
            full += self.shell(
                f"""run-as {GAME} sh -c 'cd no_backup/reports || exit 1; """
                """f=$(ls session-*.log 2>/dev/null | sort | tail -n 1); """
                """if [ -n "$f" ];then tail -n 650 "$f";fi'""", check=False)
        if not full.strip():
            full = current
        if "lab mode=" in full and f"lab mode={mode}" not in full:
            raise LabError("Stale session logs, do not attribute to this run")
        state = self.record("game-" + mode, start, stamp + "\n" + full, "base" if mode == "base" else "lab")
        if state == "FRAME" and self.remaining > 25:
            # Only capture the freshly installed test app. Never save the system UI or another app.
            time.sleep(5)
            self.capture_game(mode)
        return state

    def capture_game(self, mode):
        def game_focused():
            return GAME + "/" in self.shell("dumpsys window | grep mCurrentFocus", timeout=4, check=False)
        try:
            if not game_focused():
                return
            image = subprocess.run([ADB, "-s", self.serial, "exec-out", "screencap", "-p"],
                                   timeout=min(10, max(1, self.remaining - 6)), capture_output=True)
            if image.returncode == 0 and image.stdout.startswith(b"\x89PNG\r\n\x1a\n") and game_focused():
                (self.out / ("frame-" + mode + ".png")).write_bytes(image.stdout)
        except (LabError, OSError, subprocess.TimeoutExpired):
            pass  # Frame delivery is recorded independently in startup.log.

    def execute(self, depth, repeat, matrix=False):
        if depth == "game-only":
            self.full_game()
            return
        self.install("HuskStart")
        if self.probe("runtime") != "OK" or depth == "runtime":
            return
        self.install("Probe" if depth == "probe" else "Loader")
        basic = self.probe("base")
        if basic in ("PROOT_DENIED", "HUSK_FAILED", "ABI_MISMATCH", "ELF_PAGE_ALIGNMENT", "X11_FAILED", "DEVICE_IO"):
            return
        if basic != "OK" and self.remaining > 60:
            self.probe("interpreter")
        if depth == "probe":
            return
        if matrix:
            for name in ("loader", "loader-trace", "loader-direct", "loader-preload",
                         "loader-cwd", "loader-notouch", "loader-interpreter"):
                if self.remaining < 48:
                    raise Deadline("Pre-entry comparison stopped at the time limit")
                self.probe(name)
            return
        for i in range(repeat):
            status = self.probe("loader")
            if status != "OK":
                if self.remaining > 50:
                    self.probe("loader-trace")
                if self.remaining > 50:
                    self.probe("loader-interpreter")
                return
            if self.remaining < 65:
                break
        if depth == "game":
            self.full_game()

    def full_game(self):
        if not self.install("GameLab"):
            self.record("game-transfer", time.monotonic(), "", "base", "TRANSFER_LIMIT")
            return
        self.shell(f"cmd locale set-app-locales {GAME} --locales zh-CN", check=False)
        status = self.game("base")
        if status in ("FRAME", "PROOT_DENIED", "X11_FAILED", "ABI_MISMATCH", "ELF_PAGE_ALIGNMENT", "EARLY_ILL"):
            return
        if self.remaining > 70:
            self.game("trace")
        if self.remaining > 70:
            self.game("interpreter")

    def stop(self):
        # No global pkill. Nothing outside these two disposable package IDs can be stopped.
        if self.recent:
            try:
                self.shell("; ".join("am force-stop " + p for p in sorted(self.recent)),
                           timeout=4, check=False)
            except LabError:
                pass


def codes(output):
    return set(re.findall(r"(?m)^\s*([A-Za-z0-9_-]{3,160})\s*$", output))


def get_reservation_id(text):
    clean = re.sub(r"\x1b\[[0-9;]*m", "", text)
    for pattern in (
        r"(?i)\bremote\s+connect\s+['\x60\"]?([a-zA-Z0-9_-]{3,160})\b",
        r"(?i)\breservations/([a-zA-Z0-9_-]{3,160})\b",
        r"(?i)\breservation(?:\s+ID)?\s*[:=]\s*['\x60\"]?([a-zA-Z0-9_-]{3,160})\b",
        r"(?i)\breservation\s+['\x60\"]?([a-z0-9_-]{6,160})['\x60\"]?\s+(?:until|expires|created|will|for)",
    ):
        m = re.search(pattern, clean)
        if m and m[1].lower() not in ("created", "failed", "available", "expires", "waiting"):
            return m[1]
    return None


def mapped_port(text, rid):
    # The CLI stores only the active reservation -> local TCP port mapping here.
    if not re.fullmatch(r"[a-zA-Z0-9_-]{3,160}", rid):
        raise LabError("Bad reservation ID")
    ports = set()
    for row in text.splitlines():
        key, sep, port = row.partition("=")
        if not sep or key.lstrip().startswith(("#", "!")):
            continue
        if key.strip().split("/")[-1] not in (rid, "session-" + rid):
            continue
        if port.strip().isdigit() and 1024 <= int(port) <= 65535:
            ports.add(int(port))
    if len(ports) > 1:
        raise LabError("Ambiguous port assignment")
    return next(iter(ports), None)


def foreground_link(project, rid, deadline):
    # This is the same process the CLI's 'connect' launches. On slow networks the default
    # launcher terminates it after 100 x 50ms. Keep its lifetime tied to this lease.
    state = Path.home() / ".android/cli/remote-devices/active-connections.properties"
    if state.exists() and mapped_port(state.read_text("latin1"), rid):
        raise LabError("Unexpected pre-existing connection")
    print("Cloud: waiting for the Android CLI connection", flush=True)
    until = min(deadline - SAFETY, time.monotonic() + 90)
    for attempt in range(2):
        process = subprocess.Popen(
            [CLI, "device", "remote", "daemon-connect", rid, "--project=" + project],
            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env=cli_env(),
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        try:
            while time.monotonic() < until:
                if process.poll() is not None:
                    msg = scrub(process.communicate()[0].decode("utf-8", "replace")[-470:])
                    if not attempt and "UNAVAILABLE" in msg:
                        break
                    raise LabError("Android CLI background connection stopped: " + msg)
                if state.exists():
                    try:
                        port = mapped_port(state.read_text("latin1"), rid)
                    except OSError:
                        port = None
                    if port:
                        return process, port
                time.sleep(0.25)
            else:
                raise Deadline("The Android CLI did not map the reservation port")
        except BaseException:
            if process.poll() is None:
                process.terminate()
            raise
    raise LabError("No remote port")


class Lease:
    """Never disconnect an existing reservation. Do not extend or make a second booking."""
    def __init__(self, project, model, out):
        if not re.fullmatch(r"[a-z][a-z0-9-]{4,28}[a-z0-9]", project):
            raise LabError("Bad project ID")
        if not re.fullmatch(r"[a-zA-Z0-9_.-]+/3[0-9]", model):
            raise LabError("Bad model or API")
        self.project, self.model, self.out = project, model, out
        self.id = None
        self.before = set()
        self.old = set()
        self.close_status = "NOT_RESERVED"
        self.link = None

    def remote(self, *args, timeout=45):
        print("Cloud:", args[0], flush=True)
        tries = 3 if args[0] in ("list", "models") else 1
        for attempt in range(tries):
            try:
                result = command([CLI, "device", "remote", *args, "--project=" + self.project], timeout)
                break
            except LabError as err:
                if args[0] == "list" and re.search(r"(?m)^No reservations found\.\s*$", str(err)):
                    return ""
                if attempt + 1 >= tries or not re.search(r"UNAVAILABLE|timed out|DEADLINE_EXCEEDED", str(err)):
                    raise
                time.sleep(2 + attempt)
        if args[0] in ("create", "connect", "remove"):
            summary = [scrub(l[:250]) for l in result.splitlines() if re.search(
                r"(?i)reserv|connect|port\b|expires|released|not available|billing|error:", l) and not PRIVATE.search(l)]
            (self.out / (args[0] + ".txt")).write_text("\n".join(summary[:15]), encoding="utf-8")
        return result

    def precheck(self):
        auth = command([CLI, "auth", "status"], timeout=50)
        if re.search(r"(?i)not logged|not signed|please sign|auth login", auth):
            raise LabError("Sign in with Android CLI before creating a reservation")
        table = command([CLI, "device", "remote", "projects", "--all"], timeout=60)
        if not billing_disabled(table, self.project):
            raise LabError("Cannot confirm API access, permissions and disabled billing. No booking.")
        if self.model not in self.remote("models", timeout=55).split():
            raise LabError("Model/API not offered to this project. No reservation created.")
        self.before = codes(self.remote("list", "--short"))
        self.old = connected()
        print("Preflight passed", self.model, flush=True)

    def acquire(self, deadline):
        self.close_status = "CREATE_UNCONFIRMED"
        answer = self.remote("create", self.model, "--connect=false", timeout=42)
        rid = get_reservation_id(answer)
        if not rid or rid in self.before:
            fresh = codes(self.remote("list", "--short")) - self.before
            candidates = [i for i in fresh if re.search(r"(?<![\w-])" + re.escape(i) + r"(?![\w-])", answer)]
            if len(candidates) != 1:
                raise LabError("No verified new reservation ID. Inspect the project reservation list; no automatic retry.")
            rid = candidates[0]
        self.id = rid
        print("Reservation ID:", rid, flush=True)
        self.close_status = "RESERVED"
        (self.out / "reservation.txt").write_text(
            f"android device remote remove {rid} --project={self.project}\n", encoding="utf-8")
        left = deadline - time.monotonic() - SAFETY
        if left < 10:
            raise Deadline("No time to connect")
        self.link, port = foreground_link(self.project, rid, deadline)
        print("Connected ADB port", port, flush=True)
        until = min(deadline - SAFETY, time.monotonic() + 15)
        tried_connect = False
        while time.monotonic() < until:
            added = connected() - self.old
            targets = {f"127.0.0.1:{port}", f"localhost:{port}", f"[::1]:{port}"} & added
            if len(targets) == 1:
                return targets.pop()
            if not tried_connect and not (self.old & {f"localhost:{port}", f"127.0.0.1:{port}", f"[::1]:{port}"}):
                time.sleep(0.8)
                if self.link.poll() is None:
                    command([ADB, "connect", f"localhost:{port}"], timeout=7, check=False)
                tried_connect = True
            time.sleep(0.5)
        raise LabError("Connected port did not appear as one new ADB device")

    def close(self):
        if not self.id:
            return
        self.close_status = "RETURN_UNCONFIRMED"
        # Removing a reservation releases the device. Disconnect alone does not release it.
        for attempt in range(2):
            try:
                self.remote("remove", self.id, timeout=32)
                self.close_status = "RETURNED"
                break
            except (LabError, OSError):
                if attempt == 0:
                    time.sleep(1)
        if self.link is not None:
            try:
                self.link.communicate(timeout=3)
            except subprocess.TimeoutExpired:
                self.link.terminate()
        print("Reservation:", self.close_status, flush=True)
        if self.close_status != "RETURNED":
            print("Check the reservation immediately. See", self.out / "reservation.txt", flush=True)


def symbolize(folder, item):
    name = {"base": "libpabox_box64.so", "lab": "libpabox_box64_lab.so",
            "loader": "libpabox_box64_loader.so"}.get(item.variant)
    if not name:
        return []
    path = folder / "symbols" / name
    if not path.exists():
        path = KIT / "symbols" / name
    llvm = SDK / "ndk/27.0.12077973/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-addr2line.exe"
    if not path.exists() or not llvm.exists():
        return []
    # Only use fixed executable PT_LOAD ranges, never pass arbitrary JIT or driver addresses.
    with path.open("rb") as f:
        header = f.read(64)
        if header[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", header, 16)[0] != 2:
            return []
        f.seek(struct.unpack_from("<Q", header, 32)[0])
        size, count = struct.unpack_from("<HH", header, 54)
        executable = []
        for _ in range(count):
            ptype, flags, _, addr, _, _, length, _ = struct.unpack("<IIQQQQQQ", f.read(size)[:56])
            if ptype == 1 and flags & 1:
                executable.append((addr, addr + length))
    log = (folder / item.evidence).read_text(encoding="utf-8")
    addresses = set()
    for line in log.splitlines():
        if not re.search("LAB_SIGNAL|NativeBT|SIGSEGV|SIGILL|SIGBUS", line):
            continue
        for pc in re.findall(r"(?<!x64)(?:\bpc=|\blr=|@|\[)(0x[0-9A-Fa-f]+)", line):
            if any(low <= int(pc, 16) < high for low, high in executable):
                addresses.add(hex(int(pc, 16)))
    if not addresses:
        return []
    chosen = sorted(addresses)[:70]
    functions = command([llvm, "-C", "-f", "-e", path, *chosen]).splitlines()
    return [f"{pc} {fn}" for pc, fn in zip(chosen, functions[::2])]


def report(out, steps, release, problem, seconds):
    lines = ["# PABox 设备测试", "", f"设备阶段用时约 {seconds:.1f} 秒，云端归还状态为 {release}。", ""]
    if problem:
        lines.append(f"**{problem}**\n")
    if release in ("RETURN_UNCONFIRMED", "CREATE_UNCONFIRMED"):
        lines.append("**请立即核对云端预约，尚未确认归还。**\n")
    for item in steps:
        lines.append(f"## {item.name} · {item.state} · {item.elapsed}s")
        lines.append(f"{LABELS[item.state]}。[筛选记录]({item.evidence})\n")
        logs = (out / item.evidence).read_text(encoding="utf-8")
        marks = [l for l in logs.splitlines() if re.search(
            r"LAB_(?:IO|SIGNAL|ELF|GAME_ENTRY_READY|ASOUND_OK|GUEST_ENTRY)|Calling Init|Using (?:emulated|native)|"
            r"stage=worker|failure=|ptrace\(TRACEME\)|CANNOT LINK|containerExit=", l)]
        if marks:
            lines += ["\x60\x60\x60text", *[s[:220] for s in marks[-7:]], "\x60\x60\x60", ""]
        try:
            decoded = symbolize(out, item)
            if decoded:
                lines += ["匹配该轮 Box64 的函数", "", *["- " + f for f in decoded], ""]
        except (OSError, LabError, struct.error) as e:
            lines.append("地址未解析，已保留对应日志。")
    lines += ["## 判读范围", "", "Husk 与 X11 失败时尚未运行游戏。合成探针验证基础加载能力。"
              "私有加载测试在游戏入口前停止。完整包以首帧作为此次验证终点。"
              "最后出现的库名、信号处理器收到的信号均不能单独确认根因。", ""]
    (out / "report.md").write_text("\n".join(lines), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="action", required=True)
    sub.add_parser("check", help="Check APKs offline; no cloud calls")
    ready = sub.add_parser("ready", help="Read-only account, project and catalog checks")
    ready.add_argument("--project", required=True)
    ready.add_argument("--model", default="kansas/35")
    z = sub.add_parser("zip", help="Read local, redacted PABox logs only")
    z.add_argument("archive", type=Path, nargs="+")
    for key in ("run", "cloud"):
        p = sub.add_parser(key)
        p.add_argument("--depth", choices=("runtime", "probe", "loader", "game", "game-only"), default="probe")
        p.add_argument("--matrix", action="store_true", help="Additional pre-entry comparisons only")
        p.add_argument("--repeat", type=int, choices=(1, 2, 3), default=2)
        p.add_argument("--seconds", type=int, default=420)
        p.add_argument("--private", action="store_true", help="Allow selected private fixture on the specified device")
        if key == "cloud":
            p.add_argument("--project", required=True)
            p.add_argument("--model", default="kansas/35")
            p.add_argument("--reserve", action="store_true", required=True)
        else:
            p.add_argument("--serial", required=True)
            p.add_argument("--allow-emulator", action="store_true")
    a = parser.parse_args()
    if a.action == "ready":
        lease = Lease(a.project, a.model, KIT)
        lease.precheck()
        print("Billing disabled. No new reservation created.")
        return 0
    if a.action == "zip":
        for file in a.archive:
            print(file.name)
            zip_report(file)
        return 0
    if a.action == "check":
        check_files("probe")
        check_files("game", detail=False)
        for name in ("Loader", "GameLab"):
            print(f"{apk(name).name}: {apk(name).stat().st_size / 1048576:.2f} MiB (private)")
        print("Offline check complete. No reservation was created.")
        return 0
    if not 90 <= a.seconds <= 1200:
        parser.error("--seconds must be in 90..1200")
    if a.matrix and a.depth != "loader":
        parser.error("Use --matrix only with --depth loader")
    if a.depth in ("loader", "game", "game-only") and not a.private:
        parser.error("Private builds require --private")
    check_files(a.depth)
    out = KIT / "results" / dt.datetime.now().strftime("%Y%m%d-%H%M%S-%f")
    out.mkdir(parents=True)
    print("Output:", out, flush=True)
    lease = None
    runner = None
    if a.action == "cloud":
        lease = Lease(a.project, a.model, out)
        lease.precheck()
    elif a.serial not in connected() or a.serial.startswith("-"):
        raise LabError("Specify one connected ADB serial")
    start = time.monotonic()
    problem = ""
    deadline = start + a.seconds
    try:
        target = lease.acquire(deadline) if lease else a.serial
        runner = Runner(target, out, deadline, getattr(a, "allow_emulator", False))
        runner.device(a.model if lease else None)
        runner.execute(a.depth, a.repeat, a.matrix)
    except (LabError, OSError, KeyboardInterrupt) as e:
        problem = scrub(str(e)) or "Interrupted"
        print(problem, flush=True)
    finally:
        try:
            if runner:
                runner.stop()
        finally:
            if lease:
                lease.close()
        release = lease.close_status if lease else "EXTERNAL"
        steps = runner.steps if runner else []
        report(out, steps, release, problem, time.monotonic() - start)
        print("Report:", out / "report.md")
    if problem or release not in ("EXTERNAL", "RETURNED"):
        return 2
    return 0 if steps and all(i.state in ("OK", "FRAME") for i in steps) else 1


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (LabError, OSError, zipfile.BadZipFile) as exc:
        print(str(exc), file=sys.stderr)
        raise SystemExit(2)
