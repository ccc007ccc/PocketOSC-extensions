# PocketOSC 扩展

在 [PocketOSC](https://github.com/ccc007ccc/PocketOSC) 的扩展中心安装、配置、更新和删除语音识别与翻译扩展。**手机和头显都只需要安装 PocketOSC**。需要含扩展中心的 0.6.8 或更高版本，0.6.7 没有这个入口。

## 安装

打开「设置 → 扩展中心 → 目录」。离线扩展可选语言，点「下载并安装」后会一并准备所选模型和运行库。完成后回到「已安装」，点「用于语音识别」或「用于文字翻译」。点卡片标题可查看作者、来源和版本。选用扩展不会改写原模型中心的配置。

也可以用下面的文件链接打开 GitHub 文件页，保存原始 `.pocketoscx` 文件，再从「已安装 → 导入扩展包」选择。导入离线扩展后，可以在「管理模型」下载或导入对应的原始模型包。首次准备运行库需要联网。扩展文件是 UTF-8 JSON，只包含指定引擎的数据。

| 扩展文件 | 使用方式 | 验证范围 |
| --- | --- | --- |
| [微信输入法 · 离线语音识别](wetype/wetype.pocketoscx) | 普通话，模型和词表从腾讯的语音包按需获取。本机识别，可选局域网共享 | Android 真机合成语音、听写、字幕、局域网发现与识别 |
| [Vosk · 离线语音识别](vosk/vosk.pocketoscx) | 普通话、美式英语小模型，按语言下载，可选局域网共享 | Android 真机英文合成语音、听写、字幕、局域网发现与识别 |
| [百度 · 普通话短语音识别](baidu/baidu.pocketoscx) | 需要已开通短语音识别的百度智能云 API Key 和 Secret Key。语音分段发给百度，只有最终结果 | 模拟接口、Android 账号存取和未配置时拒绝请求，未验证真实计费调用 |
| [DeepL · 文字翻译](deepl/deepl.pocketoscx) | 填入 DeepL API 密钥并选择 Free 或 Pro，向相应服务发送待译文字。支持中英日韩 | 模拟接口、Android 账号存取和未配置时拒绝请求，未验证真实计费调用 |

正式收录范围见[独立索引](https://github.com/ccc007ccc/PocketOSC-extension-index)。目录安装的扩展从原目录更新，本地文件导入的扩展通过导入更高版本更新。删除前会在应用内确认，同时清理对应模型、账号和任务选择。

云端需要自己的服务商账号，可能产生费用。保存账号只写入 PocketOSC 私有存储，密钥由 Android Keystore 保护。各扩展的账号分开保存，不会读取模型中心已有的账号。运行库与模型由主应用按固定地址和摘要校验，按需获取。模型和服务适用各自的使用条款，请确认自己有权使用。

## 从手机共享到头显

1. 手机准备好离线模型，在「已安装」中点「共享此模型到局域网」。保持手机连接 Wi-Fi 或以太网，允许 PocketOSC 在后台运行。
2. 头显打开「扩展中心 → 局域网 → 查找局域网扩展」，选择手机提供的识别服务。接收端无需下载该模型。
3. 手机点「停止共享并断开所有设备」即可结束。离开当前网络也会停止。服务不会随设备重启自动开启。

仅在可信网络使用。同一子网内的设备无需配对，语音及结果经明文 TCP 传输。共享端只提供选中的语言。手机实测使用同机独立会话，双机、Quest 和 PICO 仍需分别验证。

## 源码与复验

- [protocol](protocol) 维护请求常量与局域网编解码。[engine](engine) 提供统一 PCM16LE 音频接口、识别队列及局域网语音服务。
- [providers](providers) 是编入 PocketOSC 的 Android 引擎源码库。主程序按提交和文件摘要锁定源码，在私有进程内执行。更新已有引擎的数据可单独发布，新底层引擎随主程序版本发布。
- [无权重图生成器](wetype/build_graph.py) 用 Python 和 ONNX 1.24.0 从已授权的指定模型文件读取张量布局并构造计算图。输出只能引用同目录的模型数据。运行库和权重均不包含在本仓库。
- 包格式、收录要求与检查脚本见[索引说明](https://github.com/ccc007ccc/PocketOSC-extension-index/blob/main/docs/submission.zh-CN.md)。许可说明见 [NOTICE.txt](NOTICE.txt)。

准备 JDK 21、Android SDK 37.2、Build-Tools 37.0.0 和 Python 3，设置 `ANDROID_HOME`。在工程根目录运行以下命令。最后一条需要相邻目录中的 PocketOSC 主仓。

```sh
./gradlew :protocol:test :engine:test :providers:test :providers:lintDebug :providers:lintRelease
python3 tools/check-protocol.py ../PocketOSC
```
