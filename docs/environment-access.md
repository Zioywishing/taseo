# 跨环境访问 / Environment access

## 从 A 进入 B

1. 打开环境管理，在已运行的 A 下点「从 A 访问其他环境」。选中 B，选择 SSH，保存。每个目标独立授权，默认关闭。
2. 在 A 的终端或 Agent 中运行 `taseo-ssh <id>`。执行单条命令可用 `taseo-ssh <id> 'cd /root/workspace && ls'`。若终端重置了 PATH，命令完整路径为 `/opt/taseo-scripts/taseo-ssh`。
3. 用完后选择「关闭」。停止 A 也会撤销授权并关闭 SSH 连接。停止 B 的 Paseo 不会关闭 SSH。SSH 允许 A 的所有进程在 B 内以客体 root 身份执行命令，只授予可信来源。

登录使用内置 Dropbear 和临时密钥。监听地址仅为 127.0.0.1。B 需要已解压的 Linux 环境、有效的 root 账户和 shell，可以没有 Node 或 Paseo。若 B 启动不了，改选 MCP 只读文件，确有需要再授予文件读写。

## 按需使用 MCP 帮助

0.5.1 在支持会话 MCP 的前台交互会话里提供 `help` 和 `list_environments`。会话不再需要全局 SSH 提示词。升级后请重新打开 Agent 会话。旧版 `environment` 工具已拆分，使用它的脚本需要改名并调整参数。

| 工具 | 参数示例 | 用途 |
| --- | --- | --- |
| `help` | `{}` | 查看当前可用的主题 |
| `help` | `{"topic":"environments"}` | 阅读引导并列出子主题 |
| `help` | `{"topic":"environments.ssh"}` | 直接查看 SSH 用法 |
| `list_environments` | `{}` | 查询已授权的目标，SSH 授权会返回可执行的登录命令 |
| `settings` | `{"action":"read"}` | 查看当前环境的版本、权限和可用空间 |

在环境卡片或控制中心里打开 MCP 设置。基础设置默认只读，允许读写后也只能更新新窗口的默认空闲时间。WebView 默认关闭，要求 Android 9 及以上和支持多用户配置的系统 WebView。更改权限后重开会话以刷新工具列表。关闭基础设置不会撤销另行授予的跨环境权限。

启用 WebView 后，可用 `help` 查询 `webview.lifecycle`、`webview.cdp` 和 `webview.interaction`。网页在独立进程运行，按环境保留浏览器数据。同一时间只允许一个环境打开调试窗口，最多 8 个。MCP 按会话筛选窗口，CDP 调试端点由同一进程的页面共享。只对可信环境开启，避免在测试网页输入敏感信息。收到接手请求后，请在 60 秒内回到 Taseo 确认，操作结束后点「交还给 Agent」。

## MCP 文件访问

在 A 中重新打开支持会话 MCP 的交互式 Agent。仅在 SSH 不可用时授予文件权限，使用 `emergency_files` 工具。授权针对 A 的整个环境，任何能读取该目录的程序都可能看到私密信息。目标运行时读取的文件可能正在变化。写入前须停止目标并关闭到该目标的 SSH。读写授权允许更改启动脚本等敏感文件。

```jsonl
{"action":"ls","environment":"default","path":"/root"}
{"action":"read","environment":"default","path":"/root/workspace/README.md"}
{"action":"write","environment":"default","path":"/root/workspace/note.txt","content":"hello"}
```

- `list_environments` 只显示已授权的目标。SSH 权限仅返回登录命令。MCP 没有执行命令的接口。
- `ls` 每页 128 条，`offset` 为条目序号。读取每次最多 24 KiB，用返回的 `nextOffset` 续读。二进制文件指定 `encoding: "base64"`。
- `write` 写入整个小文件，默认只新建。替换已有文件须明确传入 `replace: true`。内容最多 24 KiB，包含 JSON 的请求总长最多 32 KiB。父目录必须存在。链接、特殊文件和迁移尚未提交的环境不可写。
- 目录遍历不跟随符号链接。宿主可读取当前环境集中存储的模拟硬链接，无法还原已经丢失的内容。

## Access from A to B

Grant SSH on A’s running environment card, select B and run `taseo-ssh <id>` in A. Append a quoted shell command for non-interactive use. Only A’s processes receive the client key. The loopback listener uses B’s PRoot, root account and shell independently of B’s Paseo. Revoke on A’s card or stop A. Stopping B’s Paseo alone leaves the SSH grant active.

In 0.5.1, reopen a compatible interactive session. Call `help` with no arguments for available topics, or supply a topic such as `{"topic":"environments.ssh"}` directly. Replace the previous `environment` list action with `list_environments` and an empty argument object. Use the SSH command returned for an authorized destination.

Open MCP on the environment card or in the control center to change permissions. Settings default to read only. Write access only allows changing the idle timeout for new windows. WebView is off by default and requires Android 9+ with multi-profile WebView. Only enable it for trusted environments. Browser data persists per environment. Up to eight windows in one environment can share a debugging endpoint, including windows from different sessions. See `webview.cdp` and `webview.interaction` in the help tool. Reopen the agent session to refresh tools.

For file recovery, select MCP read or read/write instead and reopen a compatible interactive agent session. Use the `emergency_files` requests above. The grant applies to the whole source environment. Read access may expose secrets. Write access can alter startup files. Only authorize trusted sources. Stop the destination and revoke SSH before writing. Writes create a regular file by default. Pass `replace: true` to replace one. Writes never follow links. The payload limit is 24 KiB within a 32 KiB JSON request. Read larger files with `offset` and `nextOffset`.

Upgrading from 0.4.3 retires `/mnt/taseo-envs/<id>`. Old mount settings grant no access. Phone shared storage settings are unchanged.

## Android integration test

Use an ARM64 test device with USB debugging, a Linux host with the Android SDK, Bash, curl, dpkg-deb and tar, and a fresh test installation. Fixtures are checksum-pinned and are only loaded into the lab package. The source runs Node and the bundled stdio MCP with a test daemon registration. The destination has no Node or Paseo. The probe removes its shell before checking the fallback.

```sh
export ANDROID_SERIAL='your-device-serial'
(cd android && ./gradlew -PaccessLab :app:assembleDebug :app:assembleDebugAndroidTest)
adb install -t android/app/build/outputs/apk/debug/app-debug.apk
adb install -t android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
scripts/test-environment-access.sh
adb uninstall com.miaospring.taseo.accesslab.test
adb uninstall com.miaospring.taseo.accesslab
```
