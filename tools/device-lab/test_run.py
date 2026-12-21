"""Offline replay only. No Google, ADB or installed package is required."""
import os
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import run


class LaunchScript(unittest.TestCase):
    def test_online_game_uses_the_managed_sdk_alias(self):
        script = run.HERE.parents[1] / "app/src/main/assets/steam-desktop.sh"
        text = script.read_text(encoding="utf-8")
        paths = text[text.index('    guest="$runtime/guest-libs"'):text.index('    launch_stage game-directory')]
        shell = shutil.which("sh")
        if not shell and os.name == "nt" and shutil.which("git"):
            shell = str(Path(shutil.which("git")).parents[1] / "bin/sh.exe")
        for mode in ("local", "steam"):
            with self.subTest(mode=mode):
                result = subprocess.run(
                    [shell, "-eu", "-c", paths + 'printf "%s" "$steam_game_libs"'],
                    env=dict(os.environ, launch_mode=mode, backend="steam", runtime="runtime",
                             game="Prison Architect", app_data="app", home="profile"),
                    text=True, capture_output=True, check=True,
                )
                expected = ["Prison Architect/lib64", "runtime/guest-libs/lib",
                            "app/files/dependencies/linux-x86_64"]
                if mode == "steam":
                    expected.append("profile/.steam/sdk64")
                self.assertEqual(result.stdout.split(":"), expected)

    def test_fex_preloads_for_both_launch_modes(self):
        # Execute the real launcher setup with paths containing spaces and both backends.
        shell = shutil.which("sh")
        if not shell and os.name == "nt" and shutil.which("git"):
            shell = str(Path(shutil.which("git")).parents[1] / "bin/sh.exe")
        self.assertTrue(shell, "sh or Git for Windows is needed for launcher tests")
        script = run.HERE.parents[1] / "app/src/main/assets/steam-desktop.sh"
        subprocess.run([shell, "-n", str(script)], check=True)
        text = script.read_text(encoding="utf-8")
        setup = text[text.index("\n    game_preload=\n"):text.index("    game_has_run=1")]
        self.assertNotIn("box64", text.lower())
        worker = text[text.index('    preloads="$worker/'):text.index("    export FEX_ROOTFS")]
        program = ('session="$PWD"\nfex="$PWD/fex"\nrootfs="$PWD"\nworker=w\nnative=n\n'
                   + setup + "\n" + worker + '\ncat "$rootfs/etc/ld.so.preload"')
        with tempfile.TemporaryDirectory(prefix="PABox lab ") as folder:
            (Path(folder) / "etc").mkdir()
            for mode in ("local", "steam"):
                for touch in (False, True):
                    with self.subTest(mode=mode, touch=touch):
                        (Path(folder) / "game-touch-state").write_bytes(b"test" if touch else b"")
                        result = subprocess.run(
                            [shell, "-eu", "-c", program], cwd=folder,
                            env=dict(os.environ, backend=mode, launch_mode=mode),
                            text=True, capture_output=True, check=True,
                        )
                        paths = [p.split("/")[-1] for p in result.stdout.strip().split(":") if p]
                        expected = ["pa-posix.so", "steam-workshop-link.so"] if mode == "steam" else []
                        if touch:
                            expected.append("game-touch-state.so")
                        self.assertEqual(paths, expected)


class Analysis(unittest.TestCase):
    def test_stage_is_not_root_cause(self):
        self.assertEqual(run.classify("PABOX_TRACE signal tid=1 sig=11"), "INCONCLUSIVE")
        self.assertEqual(run.classify("PABOX_TRACE death pid=1 signal=11"), "WORKER_SEGV")
        self.assertEqual(run.classify("PABOX_TRACE syscall tid=1 nr=439\nworkerExit=139"), "WORKER_SEGV")
        self.assertEqual(run.classify("containerExit=132"), "EARLY_ILL")
        self.assertEqual(run.classify("containerExit=21"), "X11_FAILED")
        self.assertEqual(run.classify("containerExit=21\nis for EM_AARCH64 (183) instead of EM_X86_64 (62)"), "ABI_MISMATCH")

    def test_loader_success_requires_dependency_check(self):
        self.assertEqual(run.classify("LAB worker exit=0", "loader"), "INCONCLUSIVE")
        self.assertEqual(run.classify("LAB worker exit=0\nLAB_DEPENDENCIES_OK", "loader-trace"), "OK")
        self.assertEqual(run.classify("LAB worker exit=0\nLAB_DEPENDENCIES_OK", "base"), "INCONCLUSIVE")
        self.assertEqual(run.classify("First nonblack GPU frame delivered to Android"), "FRAME")

    def test_only_own_crash_and_only_this_run(self):
        def example(pid, package, timestamp):
            return (f"{timestamp}.010 {pid} 12 F DEBUG : Cmdline: /data/app/xx/{package}-xyz/lib/arm64/worker\n"
                    f"{timestamp}.011 {pid} 12 F DEBUG : signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x1\n"
                    f"{timestamp}.012 {pid} 12 F DEBUG : #00 pc 00001230 /data/app/other/private/lib{pid}.so\n")
        data = (example(100, run.LAB, 1670000000) + example(102, run.GAME, 1670000050) +
                example(103, run.LAB, 1670000030) + example(104, "com.other.game", 1670000090))
        result = run.clean_crash(data, run.LAB, 1670000010)
        self.assertEqual(result, "signal 11 (SIGSEGV) code=1 fault=0x1\n#00 pc 00001230 lib103.so")

    def test_redact_account_and_keep_pc(self):
        s = run.select_log("PABOX_TRACE signal pc=0x0000000034d517f4\nCookie=private LAB\n"
                           "startup stage=foo person@example.com\nunrelated content\n")
        self.assertIn("0x0000000034d517f4", s)
        for item in ("person@", "private", "unrelated"):
            self.assertNotIn(item, s)

    def test_zip_keeps_sessions_separate(self):
        with tempfile.TemporaryDirectory() as tmp:
            z = Path(tmp) / "report.zip"
            with zipfile.ZipFile(z, "w") as f:
                f.writestr("live/1/game.log", "PABOX_TRACE signal tid=1 sig=11\n")
                f.writestr("live/1/launch.log", "Segmentation fault")
                f.writestr("history/session-1/x.log", "failure=x11-start")
                f.writestr("launcher/launcher.log", "not part of the session")
                f.writestr("../other", "ignored")
            self.assertEqual(dict(run.zip_report(z)), {"live/1": "WORKER_SEGV", "history/session-1": "X11_FAILED"})

    def test_alignment_error_in_steam_log_has_its_own_verdict(self):
        line = "steam: error while loading shared libraries: " + run.ELF_ALIGNMENT
        self.assertEqual(run.classify(run.select_log(line + "\ncontainerExit=21")), "ELF_PAGE_ALIGNMENT")
        with tempfile.TemporaryDirectory() as tmp:
            z = Path(tmp) / "alignment.zip"
            with zipfile.ZipFile(z, "w") as f:
                f.writestr("live/1/steam.log", line)
                f.writestr("live/1/startup.log", "stage=steam-start exit=127")
                f.writestr("history/session-2/webhelper.log", "Segmentation fault")
                f.writestr("history/session-2/game.log", "First nonblack GPU frame delivered to Android")
            self.assertEqual(dict(run.zip_report(z)), {"live/1": "ELF_PAGE_ALIGNMENT", "history/session-2": "FRAME"})

    def test_only_tap_correct_action(self):
        xml = '<?xml version="1.0"?><hierarchy><node text="开始游戏" package="' + run.GAME + '" bounds="[4,6][40,60]"/></hierarchy>'
        self.assertEqual(run.lab_tap(xml), ("开始游戏", 22, 33))
        self.assertIsNone(run.lab_tap(xml.replace("开始游戏", "上传日志")))
        self.assertIsNone(run.lab_tap(xml.replace(run.GAME, "com.youfeng.pabox")))
        self.assertIsNone(run.lab_tap("incomplete"))


class Workflow(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.out = Path(tmp.name)
        self.r = run.Runner("lab", self.out, time.monotonic() + 410)

    def test_live_game_logs_only_read_the_bound_desktop(self):
        shell = shutil.which("sh")
        if not shell and os.name == "nt" and shutil.which("git"):
            shell = str(Path(shutil.which("git")).parents[1] / "bin/sh.exe")
        root = self.out / "files/steam-runtime"
        active = root / "tmp"
        active.mkdir(parents=True)
        (active / "husk.log").write_text("active only")
        (self.out / "cache/pa1").mkdir(parents=True)
        (self.out / "cache/pa1/game.log").write_text("obsolete")
        def read(command, check):
            prefix = f"run-as {run.GAME} sh -c '"
            self.assertTrue(command.startswith(prefix) and command.endswith("'"))
            return subprocess.check_output([shell, "-c", command[len(prefix):-1]], text=True, cwd=self.out)
        with patch.object(self.r, "shell", side_effect=read):
            self.assertEqual(self.r.game_logs(), "")
            (active / ".pabox-session").touch()
            result = self.r.game_logs(tail=True)
            self.assertIn("active only", result)
            self.assertNotIn("obsolete", result)

    def test_abi_error_ends_after_small_package(self):
        with patch.object(self.r, "install") as install, patch.object(self.r, "probe", return_value="ABI_MISMATCH"):
            self.r.execute("game", 3)
            install.assert_called_once_with("HuskStart")

    def test_matrix_no_full_game_and_precise_phase(self):
        with patch.object(self.r, "install") as install, patch.object(self.r, "probe", return_value="OK") as probe:
            self.r.execute("loader", 1, True)
            self.assertEqual([i.args[0] for i in install.call_args_list], ["HuskStart", "Loader"])
            self.assertIn("loader-preload", [i.args[0] for i in probe.call_args_list])
            self.assertEqual(probe.call_count, 7)

    def test_worker_signal_requires_a_fatal_exit(self):
        detail = "PABOX_TRACE syscall tid=1 nr=437\nPABOX_TRACE signal tid=1 sig=31"
        self.assertEqual(run.classify(run.select_log(detail)), "INCONCLUSIVE")
        self.assertEqual(run.classify(run.select_log(detail + "\nPABOX_TRACE death pid=1 signal=31")), "WORKER_SIGSYS")
        self.assertEqual(run.classify("LAB worker exit=159"), "WORKER_SIGSYS")

    def test_loader_reproduction_does_not_transfer_game(self):
        result = {"runtime": "OK", "base": "OK", "loader": "WORKER_SEGV",
                  "loader-trace": "WORKER_SEGV"}
        with patch.object(self.r, "install") as install, patch.object(self.r, "probe", side_effect=result.get) as probe:
            self.r.execute("game", 2)
            self.assertEqual([i.args[0] for i in install.call_args_list], ["HuskStart", "Loader"])
            self.assertEqual([i.args[0] for i in probe.call_args_list], list(result))

    def test_complete_branch_and_first_frame(self):
        with patch.object(self.r, "install", return_value=True), patch.object(self.r, "probe", return_value="OK"), \
                patch.object(self.r, "game", return_value="FRAME") as game, patch.object(self.r, "shell"):
            self.r.execute("game", 2)
            game.assert_called_once_with("base")

    def test_full_only_on_an_already_probed_device(self):
        self.assertEqual(run.kit_files("game-only"), ["GameLab"])
        with patch.object(self.r, "install", return_value=True) as install, \
                patch.object(self.r, "game", return_value="FRAME") as game, patch.object(self.r, "shell"):
            self.r.execute("game-only", 1)
            install.assert_called_once_with("GameLab")
            game.assert_called_once_with("base")

    def test_deadline_and_slow_transfer(self):
        self.r.deadline = time.monotonic() - 1
        with self.assertRaises(run.Deadline):
            self.r.adb("shell", "no-op")
        self.r.deadline = time.monotonic() + 185
        self.r.last_rate = 1000
        fixture = self.out / "large"
        fixture.write_bytes(b"x" * 90000)
        with patch.object(run, "apk", return_value=fixture):
            self.assertFalse(self.r.install("GameLab"))

    def test_no_booking_on_paid_or_unreadable_projects(self):
        self.assertTrue(run.billing_disabled("pabox-lab       Yes   Yes    No   ", "pabox-lab"))
        for s in ("pabox-lab Yes Yes Yes", "pabox-lab Yes No No", "pabox-lab No Yes No",
                  "other Yes Yes No", "service unavailable"):
            self.assertFalse(run.billing_disabled(s, "pabox-lab"))

    def test_empty_reservations_are_not_permission_failures(self):
        lease = run.Lease("local-test", "kansas/35", self.out)
        with patch.object(run, "command", side_effect=run.LabError("android returned 1:\nNo reservations found.\n")):
            self.assertEqual(lease.remote("list", "--short"), "")
        with patch.object(run, "command", side_effect=run.LabError("access denied")):
            with self.assertRaises(run.LabError):
                lease.remote("list", "--short")

    def test_port_only_from_this_lease(self):
        table = "projects/test/deviceSessions/session-a000=3333\nprojects/test/deviceSessions/session-b000=4444"
        self.assertEqual(run.mapped_port(table, "b000"), 4444)
        self.assertIsNone(run.mapped_port(table, "abc"))
        self.assertIsNone(run.mapped_port("other-trap-b000=4000", "b000"))

    def test_lease_fails_closed(self):
        self.assertEqual(run.get_reservation_id("Run android device remote connect lab123 --project=pabox-lab"), "lab123")
        self.assertEqual(run.get_reservation_id("Reservation ID: 1234z"), "1234z")
        self.assertIsNone(run.get_reservation_id("No devices available"))
        with patch.object(run.Lease, "remote", side_effect=["No model", "someone-else"]) as cli:
            lease = run.Lease("local-test", "kansas/35", self.out)
            with self.assertRaises(run.LabError):
                lease.acquire(time.monotonic() + 200)
            lease.close()
            self.assertEqual(cli.call_count, 2)

    def test_release_even_if_install_fails(self):
        calls = []
        def remote(*args, **kwargs):
            calls.append(args)
            return {"create": "Reservation ID: lab1", "connect": "ADB port 41789",
                    "remove": "returned"}[args[0]]
        args = ["run.py", "cloud", "--project", "local-test", "--reserve"]
        with patch.object(sys, "argv", args), patch.object(run, "KIT", self.out), \
                patch.object(run, "check_files"), patch.object(run.Lease, "precheck"), \
                patch.object(run.Lease, "remote", side_effect=remote), \
                patch.object(run, "foreground_link", return_value=(None, 41789)), \
                patch.object(run, "connected", return_value={"127.0.0.1:41789", "other"}), \
                patch.object(run.Runner, "device"), patch.object(run.Runner, "execute", side_effect=run.Deadline("timeout")):
            self.assertEqual(run.main(), 2)
        self.assertEqual(calls[-1], ("remove", "lab1"))
        self.assertEqual(sum(c[0] == "create" for c in calls), 1)


if __name__ == "__main__":
    unittest.main()
