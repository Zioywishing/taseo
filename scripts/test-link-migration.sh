#!/usr/bin/env bash
# First build and install :app:assembleDebug and :app:assembleDebugAndroidTest with -PmigrationLab.
set -euo pipefail
: "${ANDROID_SERIAL:?Set ANDROID_SERIAL to the test device}"
pkg=com.miaospring.taseo.migrationlab
marker=files/fixture/paused
# Keep the compiler as a regression fixture, outside the production APK.
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
(
    cd "$tmp"
    tarball=$(npm pack --silent --ignore-scripts --prefer-offline @esbuild/linux-arm64@0.25.12)
    tar xzf "$tarball" package/bin/esbuild
    echo "840ad255d6fd587b126d8b2d59ab506d8562785b9bc76249dc3b0e1bdd2ca449  package/bin/esbuild" | sha256sum -c -
    adb shell -T "run-as $pkg sh -c 'mkdir -p files && cat >files/esbuild && chmod 755 files/esbuild'" <package/bin/esbuild
)
probe() {
    adb shell am instrument -w -e mode "$1" "$pkg.test/com.miaospring.taseo.MigrationProbe"
}
verify() {
    local output
    output=$(probe "$1")
    echo "$output" >&2
    grep -q 'INSTRUMENTATION_CODE: 0' <<<"$output"
    grep '^INSTRUMENTATION_RESULT: verified=' <<<"$output"
}

expected=$(verify direct)
for phase in copy switch clean; do
    adb shell run-as "$pkg" rm -f "$marker"
    probe "$phase" &
    job=$!
    for attempt in {1..60}; do
        if adb shell run-as "$pkg" cat "$marker" 2>/dev/null | grep -q "^$phase 2/4"; then
            break
        fi
        sleep 0.2
    done
    adb shell run-as "$pkg" cat "$marker" | grep "^$phase 2/4"
    adb shell am force-stop "$pkg"
    wait "$job" || true
    actual=$(verify resume)
    [[ "$expected" == "$actual" ]] || exit 1
    echo "PASS $phase recovery: both tree hashes match direct migration"
done
