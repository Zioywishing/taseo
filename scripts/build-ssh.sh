#!/usr/bin/env bash
# Rebuild the checked-in ARM64 Dropbear multi-call executable with Zig 0.14.1.
# Use upstream build flags only. PRoot does not support fexecve for re-exec.
set -euo pipefail
out="$(cd "$(dirname "$0")"/.. && pwd)/android/app/src/main/jniLibs/arm64-v8a/libtaseo-ssh.so"
test "$(zig version)" = 0.14.1
dir=$(mktemp -d)
trap 'rm -r -- "$dir"' EXIT
cd "$dir"
curl -fsSL https://matt.ucc.asn.au/dropbear/releases/dropbear-2026.95.tar.bz2 -o db.tar.bz2
echo "931b8ed5e8f5493951af656bf0e52164e7cc49a073f8942fabb580472680ad36  db.tar.bz2" | sha256sum -c -
tar xf db.tar.bz2
cd dropbear-2026.95
export CC="zig cc -target aarch64-linux-musl -Os -s"
export AR='zig ar' RANLIB='zig ranlib' CFLAGS="-Os" LDFLAGS="-static"
cat >localoptions.h <<'END'
#define DROPBEAR_REEXEC 0
#define DROPBEAR_SVR_PASSWORD_AUTH 0
#define DROPBEAR_CLI_PASSWORD_AUTH 0
#define DROPBEAR_SVR_AGENTFWD 0
#define DROPBEAR_CLI_AGENTFWD 0
#define DROPBEAR_SVR_LOCALTCPFWD 0
#define DROPBEAR_SVR_REMOTETCPFWD 0
#define DROPBEAR_CLI_LOCALTCPFWD 0
#define DROPBEAR_CLI_REMOTETCPFWD 0
#define DROPBEAR_CLI_NETCAT 0
#define DROPBEAR_CLI_PROXYCMD 0
END
./configure --disable-zlib --disable-syslog --disable-shadow --disable-lastlog --disable-utmp --disable-utmpx --disable-wtmp --disable-wtmpx --disable-loginfunc --host=aarch64-linux-musl
make -j6 MULTI=1 PROGRAMS="dropbear dbclient dropbearkey" STATIC=1
install -m 755 dropbearmulti "$out"
