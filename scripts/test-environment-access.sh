#!/usr/bin/env bash
# Use only with the disposable -PaccessLab debug APK and its instrumentation.
set -euo pipefail
: "${ANDROID_SERIAL:?select an ARM64 Android device}"
app=com.miaospring.taseo.accesslab
adb shell run-as "$app" pwd >/dev/null
dir=$(mktemp -d)
trap 'rm -r -- "$dir"' EXIT
cd "$dir"
fetch() {
    curl -fsSL "$1" -o archive
    echo "$2  archive" | sha256sum -c -
}
deb() {
    fetch "https://deb.debian.org/debian/pool/main/$1" "$2"
    dpkg-deb -x archive files
}
deb b/busybox/busybox-static_1.37.0-6+b9_arm64.deb c833be48abfa16bc19c4966ec93e289ff1ce5d2f1476cad3a57bd105378cd15c
deb g/glibc/libc6_2.41-12+deb13u5_arm64.deb 0966fc3da1a26cc57647c68b5736f791b6e7eb498173a7993f63b6c89b4ed4f5
deb g/gcc-14/libgcc-s1_14.2.0-19_arm64.deb 1108bc87879833d6d9a145f22a4a15cddb34e065b4b5f4b97bee586adbac2851
deb g/gcc-14/libstdc++6_14.2.0-19_arm64.deb 6669b0c52a2e7c6af9adfdabce3ff6e286065cdfbc7b85280862b5f799daebee
deb g/gcc-14/libatomic1_14.2.0-19_arm64.deb 7ccff90234484bf21ae5ecb79d25b6a84b2f4038f65dd139085b2e3a937cd8dc
fetch https://nodejs.org/dist/v22.24.0/node-v22.24.0-linux-arm64.tar.xz 2c80687029b236cb3db838be270e061391b6cee0bf32ac9aa303a3f15c405152
mkdir -p node/{opt/node,lib/aarch64-linux-gnu} basic/{bin,usr/bin,root,dev,proc,sys,opt,etc,tmp}
tar xf archive --strip-components=1 -C node/opt/node node-v22.24.0-linux-arm64/bin/node
cp -L files/usr/lib/aarch64-linux-gnu/{ld-linux-aarch64.so.1,libc.so.6,libm.so.6,libpthread.so.0,libdl.so.2,libgcc_s.so.1,libstdc++.so.6,libatomic.so.1} node/lib/aarch64-linux-gnu/
ln -s aarch64-linux-gnu/ld-linux-aarch64.so.1 node/lib/ld-linux-aarch64.so.1
cp files/usr/bin/busybox basic/bin/
for cmd in sh ln cat printf pwd touch tty sleep; do ln -s busybox "basic/bin/$cmd"; done
ln -s ../../bin/busybox basic/usr/bin/env
chmod 755 basic/{root,opt}
echo root:x:0:0:root:/root:/bin/sh >basic/etc/passwd
echo root:x:0: >basic/etc/group
echo /bin/sh >basic/etc/shells
tar cf - basic node | gzip -1 | adb shell -T "run-as $app tar -xzf -"
adb shell am instrument -w "$app.test/com.miaospring.taseo.AccessProbe" | tee report
grep -q 'verified=PASS' report
