# PocketOSC Extensions

这里维护 [PocketOSC](https://github.com/ccc007ccc/PocketOSC) 的独立语音识别和文字翻译扩展。每款扩展单独安装、配置、更新和卸载。识别与翻译可分别选用不同扩展，也可搭配主程序已有的模型。

**当前状态**　源码可独立构建，要求 PocketOSC 0.6.8 或更高版本。已发布的 0.6.7 没有扩展中心。目前没有上架安装包。正式下载地址、包摘要、签名证书和已验证设备以[扩展索引](https://github.com/ccc007ccc/PocketOSC-extension-index)为准。

## 可用引擎

| 扩展 | 配置 | 数据去向 |
| --- | --- | --- |
| [Vosk 离线语音识别](vosk) | 下载普通话或美式英语小模型，选中所需语言 | 识别在安装模型的设备上完成，支持实时预览和最终结果。可选局域网共享 |
| [百度普通话短语音识别](baidu) | 在扩展里填写已开通短语音识别的 API Key 和 Secret Key | 每段语音结束后向百度申请或复用访问令牌，提交该段音频。只返回最终结果 |
| [DeepL 文字翻译](deepl) | 填写 DeepL API 密钥并选对 Free 或 Pro | 向对应的 DeepL 接口发送待译文字，目标语言支持中、英、日、韩 |

云服务按各自账号和套餐计费，取消已提交的请求仍可能产生费用。保存密钥只会写入本机，服务商在首次请求时验证账号。每个扩展使用独立的 Android 应用存储和 Keystore，主程序接收推理结果，无需读取密钥。可在扩展设置中替换或删除账号。

Vosk 安装包不含模型权重。首次下载访问 [Alpha Cephei](https://alphacephei.com/vosk/models)，校验[文件大小和 SHA-256](vosk/src/main/kotlin/io/pocketosc/extension/vosk/ModelFiles.kt)后才安装。模型可单独删除。进程最多保留一份已加载的模型，空闲约 90 秒后释放。

## 使用方式

1. 在支持扩展中心的 PocketOSC 中打开 **设置 → 扩展中心**。可在「目录」中下载已收录的版本，也可在「已安装」中导入从可信发布者取得的 `.pocketoscx`。核对包信息后按 Android 提示确认安装。
2. 打开独立扩展，下载模型或配置账号。回到扩展中心，为语音识别或文字翻译选择该扩展。仅安装不会改变当前选择。
3. 部分系统限制后台启动。若首次连接失败，先从系统应用列表手动打开一次扩展，再检查 PocketOSC 和扩展各自的后台运行、自启动及电池设置。手机、Quest 和 PICO 的设置入口随固件变化。
4. 停用会保留配置。卸载需要系统确认，Android 会清除该扩展的私有模型和账号。更换渠道需在 PocketOSC 中明确选择。

### 在同一局域网共享 Vosk

在有模型的设备上打开 Vosk，选择模型后启动共享，按提示授予本地网络和通知权限。另一台设备只需在 PocketOSC 的「扩展中心 → 局域网」中搜索并选择该服务。识别由提供方计算，客户端仍负责录音、分帧、传输和界面显示。

共享仅面向 Wi-Fi 或以太网的私有 IPv4 同一子网。发现使用 `_pocketosc-ext._tcp.`，音频和文字通过明文 TCP 传送，无需配对。**只在可信网络启用**。共享时同一子网的其他设备也可提交识别请求。可以从扩展设置或前台通知停止。离开所选网络后需重新开启。

## 工程结构

| 模块 | 职责 |
| --- | --- |
| [protocol](protocol) | 与宿主 `extension-protocol` 同步的 JVM 协议 v1，定义 Messenger 消息和局域网编解码 |
| [runtime](runtime) | 调用方校验、服务绑定、工作线程、音频队列、取消、HTTPS 请求和设置页基础控件 |
| [cloud](cloud) | 云端扩展共用的本地账号管理、加密保存和响应解析 |
| [lan](lan) | Android 局域网发现广播、前台服务和语音 TCP 服务端 |
| [vosk](vosk)、[baidu](baidu)、[deepl](deepl) | 各自的 Android 应用、引擎、设置、清单和测试 |

宿主按 16 kHz、单声道、PCM16LE 发送每帧最多 20 ms 的音频。扩展通过导出的 `io.pocketosc.extension.BIND` 服务异步回复。预览仅用于显示，分段结束后的最终结果才交给翻译和发送。每个请求独立取消。正式构建会[核对调用方的 UID、包名与签名证书](runtime/src/main/kotlin/io/pocketosc/extension/runtime/Caller.kt)。调试构建额外接受 `io.pocketosc.check` 和 `io.pocketosc.debug`，联调请使用模拟账号。

## 构建与复验

准备 JDK 21、Android SDK 37.2 和 Build-Tools 37.0.0，设置 `ANDROID_HOME`。检查脚本和打包工具使用 Python 3.11 或更高版本。运行下列命令即可独立构建，无需宿主源码、模型或云端账号。

```sh
./gradlew :protocol:test testDebugUnitTest lintDebug lintRelease assembleDebug assembleRelease
./gradlew :vosk:assembleDebugAndroidTest :cloud:assembleDebugAndroidTest
```

Debug 应用包名带 `.check`。普通 Release 在没有签名配置时生成未签名 APK。修改协议时，将包含扩展协议的宿主源码放到同级目录，运行 `python3 tools/check-protocol.py ../PocketOSC` 比对源码和测试。

- [账号实机检查](cloud/src/androidTest/kotlin/io/pocketosc/extension/cloud/AccountChecks.kt)分四次启动独立的测试应用，依次传入 `-e phase save`、`replace`、`clear`、`empty`。使用模拟账号验证跨进程重启后的保存、替换和清除。
- [模型实机检查](vosk/src/androidTest/kotlin/io/pocketosc/extension/vosk/ModelChecks.kt)仅适用于无个人配置的隔离版。将清单指定的两个原始 ZIP 放入该应用的 `cache/`，检查安装、选择、加载和移除。该测试会移除普通话模型，保留英语模型供宿主联调。
- 云端请求格式、异常和取消使用模拟响应测试。真实服务权限和计费、跨机发现、锁屏运行及头显兼容性需单独验收，不能从单测或同机回环推断。

## 生成正式扩展包

每款扩展的 `src/main/extension/manifest.json` 定义 ID、Android 包名、服务和版本。更新时保持 ID、包名和签名一致，同时递增清单版本和模块 `build.gradle` 中的 `extensionVersionCode`。

[打包任务](gradle/extension.gradle)按模块读取签名环境变量。将下表前缀分别加上 `KEYSTORE`、`ALIAS` 和 `PASSWORD`，对应密钥库绝对路径、密钥别名和密码。当前配置使用相同的库密码和密钥密码。请单独保管长期签名文件和凭据。

| 扩展 | 环境变量前缀 | 打包命令 |
| --- | --- | --- |
| Vosk | `POCKETOSC_EXT_VOSK_` | `./gradlew :vosk:packageExtension` |
| 百度 | `POCKETOSC_EXT_BAIDU_` | `./gradlew :baidu:packageExtension` |
| DeepL | `POCKETOSC_EXT_DEEPL_` | `./gradlew :deepl:packageExtension` |

[打包工具](tools/package-extension.py)校验签名、清单声明和 ZIP 对齐，在各模块的 `build/outputs/extension/` 下生成 `.pocketoscx` 和 `.sha256`，并输出清单、字节数和签名证书摘要。工具不会上传、登记索引或生成设备验收结论。

正式发布前请核对[项目声明](NOTICE.txt)与[第三方许可](vosk/src/main/extension/licenses/Vosk.txt)，验证安装、升级、停用、卸载与真实服务。上传验证过的发布资产后，按[索引收录说明](https://github.com/ccc007ccc/PocketOSC-extension-index/blob/main/docs/submission.zh-CN.md)填写实际下载地址、日期和实测设备并运行完整校验。示例和临时签名包不进入目录。
