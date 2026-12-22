#!/system/bin/sh
# Invoke from a disposable test directory on Android, never an installed game.
set -eu
[ "$#" -ge 2 ] || { echo "usage: sh trial.sh trace|timing engine..." >&2; exit 2; }
case "$1" in trace|timing) ;; *) exit 2;; esac
fixture=guest
if [ "${PABOX_REGIONS:-0}" = 1 ]; then
  fixture=region-check
  export PABOX_GAME=1 FEX_ENV="LD_LIBRARY_PATH=$PWD/root/lib64"
fi
[ -f "./$fixture" ] && [ -f ./jit ] && [ -f ./bin/FEXServer ] || exit 2
export HOME=$PWD TMPDIR=$PWD XDG_RUNTIME_DIR=$PWD
export FEX_ROOTFS=$PWD/root FEX_SERVERSOCKETPATH=${PWD##*/} FEX_OUTPUTLOG=stderr FEX_SILENTLOG=0
export FEX_CODEMAP=0 FEX_APP_CONFIG_LOCATION=$PWD/config/ FEX_APP_DATA_LOCATION=$PWD/data/ FEX_APP_CACHE_LOCATION=$PWD/cache/
mkdir -p data config cache root/lib root/usr/lib
chmod 700 host/ld-linux-aarch64.so.1 bin/FEXServer "$fixture" jit root/lib64/ld-linux-x86-64.so.2
[ -e root/lib/libc.so.6 ] || ln -s ../lib64/libc.so.6 root/lib/libc.so.6
./host/ld-linux-aarch64.so.1 --library-path "$PWD/host:$PWD/bin" bin/FEXServer --foreground --persistent=360 >server.log 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true;wait "$pid" || true' EXIT
sleep .3
cat server.log |head -6
kill -0 $pid || exit 4
uname -r
report=$1
cpu=${PABOX_CPU:-7}
case "$cpu" in ''|*[!0-9]*) exit 2;; esac
[ "$cpu" -lt 32 ] || exit 2
mask=$(printf '%x' "$((1 << cpu))")
freq=/sys/devices/system/cpu/cpu$cpu/cpufreq
shift
for name in "$@";do
  unset PABOX_LAB_REPORT
  [ "$report" = trace ] && export PABOX_LAB_REPORT=1
  case "$name" in
    stress*) prog=stress;name=${name#stress};;
    check*) prog=check;name=${name#check};;
    *) prog=$fixture;;
  esac
  mode=0
  case "$name" in
    DD) exe=bin/FEX;;
    clean) exe=./clean;;
    ir[0-9]) exe=./jit;mode=${name#ir};;
    *) exit 9;;
  esac
  chmod 700 "$exe" "$prog"
  export PABOX_LAB_IR=$mode
  echo "START $name $prog"
  rc=0
  timeout 24 taskset "$mask" ./host/ld-linux-aarch64.so.1 --library-path "$PWD/host:$PWD/bin" "$exe" ./$prog >"last.log" 2>&1 &
  trial=$!
  while kill -0 "$trial" 2>/dev/null;do
    if [ -r "$freq/scaling_cur_freq" ] && [ -r "$freq/scaling_max_freq" ]; then
      read -r hz < "$freq/scaling_cur_freq" && read -r cap < "$freq/scaling_max_freq" && echo "HZ $hz $cap"
    fi
    sleep .12
  done
  wait "$trial" || rc=$?
  cat last.log
  echo "END $rc"
  if [ "$rc" -ne 0 ];then exit $rc;fi
done
