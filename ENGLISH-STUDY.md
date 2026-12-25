# 英语剧场

从书架右上角菜单打开「英语剧场」，选择「体验职场对话」或「导入双语剧本」。[示例剧本](app/src/main/assets/study_workshop.md) 包含 6 幕和 3 个结局。每次导入都创建一个独立副本。

- 点「播放」开始朗读。可以切换英文、中文、英中或中英顺序，支持 0.75 倍和正常速度。请先安装本机中英文离线 TTS 语音。切换应用会暂停播放。
- 短按英文单词会保存语境并请求 Android 文本处理应用。外部词典可能联网。长按台词只试听，不会选择分支。
- 点「选择答复」提交，连播时读完答复等待一秒切换到下一幕。盲听模式可以重听并揭晓台词。
- 读到一半退出时，重新进入「继续学习」会从当前语种的台词开头恢复，默认暂停。点「上一幕」可更改选择。学习记录保存在本机 Room 数据库。

当前为前台学习功能。普通小说的阅读手势保持原样。后台朗读、学习记录导出和定时复习暂未实现。调试包的签名密钥由构建机器生成，跨构建安装时可能无法覆盖升级，卸载会丢失本地记录。

## 在 Linux 上构建

使用 JDK 21 和原工程的 Android SDK 环境。调试版中未裁剪的 HtmlUnit 使用 API 26 的方法，所以本分支的 ARM 调试任务指定 Android 8.0 为最低版本。默认发行配置不变。

```sh
./gradlew -ParmOnly=true -PstudyDebugApi26=true :app:assembleAppDebug :app:testAppDebugUnitTest --tests study.EnglishStudyTest
```

首次通过的 [APK 构建与单元测试](https://github.com/970573168/legado/actions/runs/51697375897) 使用提交 0e46cf7517bde69abc8fe489f89b0c5ceea768ce。安装包 ID 为 com.legado.app.debug。Room 114 的结构文件来自该次构建，增加 study_entries 和 study_words 表。升级前请用测试设备确认旧库迁移及恢复流程。
