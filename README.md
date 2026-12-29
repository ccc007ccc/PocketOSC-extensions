# PocketOSC Extensions

这里维护 PocketOSC 的独立语音识别和文字翻译扩展。每个发布单元有独立的 Android 包名、进程、配置、签名和版本。宿主通过扩展服务接口调用它们，模型和云端账号归扩展自己管理。

- [PocketOSC](https://github.com/ccc007ccc/PocketOSC) 负责设备输入、路由选择、扩展导入和任务分派。
- [扩展索引](https://github.com/ccc007ccc/PocketOSC-extension-index) 只保存经过验证的发布记录。开发示例不进入目录。
- `protocol` 是扩展协议 v1 的 JVM 源码快照，包含 Messenger 常量与局域网编解码。可独立构建，不需要克隆宿主项目。

## 协议验证

使用 JDK 21。从同级宿主仓库同步协议时，逐文件核对接口和测试，避免两个版本出现不同的消息编号、握手格式和字符长度限制。

```sh
./gradlew :protocol:test
python3 tools/check-protocol.py ../PocketOSC
```

扩展与宿主分别发布。公开代码不代表对应安装包已上架。正式下载以索引中记录的地址、摘要、签名和实测设备为准。
