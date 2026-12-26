# PRoot hard-link migration

During a normal boot, Taseo sets the **host** variable `PROOT_L2S_DIR` to the environment's `rootfs/.l2s` before running PRoot. The guest's `env -i` keeps the host path out of its environment. Putting the backing files there keeps them alive when npm renames a package and removes its old directory.

Each environment is migrated under its startup lock, before a guest command runs. It uses the same layout as newly created environments. The one-time scan skips symlinked directories and considers only absolute references to PRoot's hidden intermediates under that root. A missing backing file is reported and the damaged link is left untouched. Unexpected counts, unsafe paths and conflicting file changes halt the migration.

1. Write a durable plan to the environment's private `state/links-v1.json`. The plan records link groups, original aliases, destination slots and SHA-256 digests. Allow free space for one copy of each distinct backing file.
2. Copy each backing file once and preserve mode, modification time and the PRoot reference count. Check each copy before switching aliases by atomic rename.
3. Verify all destinations, then rename the journal to `links-v1.committed`. Until this point, every original backing file is retained. Resume by inspecting the actual files after each restart.
4. Check and remove the old intermediates and payloads. Store the root and store identity in `stage.links-v1.done`, then retire the journal. Normal boots skip the tree walk.

Writable rescue mounts are a special case. PRoot supports a single backing directory per process even when it mounts two environments. During rescue, Taseo temporarily lets PRoot keep newly linked files with their source and invalidates both completion markers. This prevents the rescued environment from depending on the lifetime of the rescuer. The next normal boot of each environment consolidates those files. Avoid package upgrades while a rescue mount is active. A pending migration must finish before the environment can be mounted for rescue.

## Reproduce the interruption test

Use a disposable ARM64 Android test install. The instrumentation refuses to modify any package except the dedicated lab package. The script requires an Android SDK, adb, npm, Bash, tar and sha256sum. It obtains a checksum-pinned ARM64 compiler fixture from the npm cache or registry. The fixture is never packaged with Taseo.

```sh
export ANDROID_SERIAL='your-device-serial'
(cd android && ./gradlew -PmigrationLab :app:assembleDebug :app:assembleDebugAndroidTest)
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
scripts/test-link-migration.sh
adb uninstall com.miaospring.taseo.migrationlab.test
adb uninstall com.miaospring.taseo.migrationlab
```

The probe creates real legacy links with the packaged PRoot, including singleton, shared and same-name groups. It compares a direct migration to a force-stop halfway through each of copying, switching and cleanup. It checks link counts, shared writes, executability and the directory digests before and after a package directory replacement. The replacement must still compile TypeScript. The probe compares contents, paths, modes and symlink targets. The JVM tests separately check modification times, repeated interruptions, partial groups and invalid inputs.
