[下载最新版本](https://codeberg.org/jianchen/DpinWindow/releases/latest) · [完整更新记录](CHANGELOG.md)

# DpinWindow

小米平板 DP-in 窗口显示工具。应用名称为 **DP-in窗口显示**，包名为 `com.maple.dpinviewer`，预览界面和现代 LSPosed / Vector 模块集成在同一 APK 中，不修改系统文件。

## 功能

- 在 Android 中显示 DP 输入，支持音频、暂停恢复、系统小窗。
- DP 音频可与 Android 应用声音同时播放；预览音频开启和关闭时协调系统静音策略，原厂 Pro 沿用系统音频路径。
- 开启系统“应用独立音量”后，预览时可在音量面板调节“DP-in窗口显示”的独立音量；媒体音量控制整体大小。
- 输入信息后显示功率：正值为 USB-C 实际输入功率，负值为电池端总耗电，包含屏幕、系统、DP-in 和反向供电。
- 双击视频区域进入或退出窗口全屏，小窗自动全屏；视频等比例居中显示，小窗尺寸和比例由系统拖拽管理。
- 支持竖屏和分屏窗口；长按视频区域打开显示模式面板，可选择保持比例的“默认”或无黑边的“铺满”，单击画面收起面板。
- 普通界面的下方预览区域与顶部标题栏等宽，横竖屏均按 16:9 计算，保留圆角；高度不足时页面可纵向滚动。
- 插线后通过“进入‘屏幕扩展’”超级岛打开预览；保留原厂 Pro 和 5 秒重连逻辑。
- Miuix 按钮、信息卡片和文字组件，跟随系统浅色或深色主题。
- 打开应用时检查 Codeberg 最新正式 Release，有更新时居中显示版本号和更新内容；点击“更新”打开该版本的发布页面。
- Release 构建启用 R8 优化、混淆和资源压缩，保留现代 Xposed 入口。

## 使用

支持 Xiaomi `yingtian`，需临时 root 和已启用的现代 LSPosed / Vector。预览作用域为 `com.milink.service`；数字回声录屏试用功能另需勾选 `com.miui.screenrecorder`。

录屏试用功能适配系统录屏 `4.16.2.6.1`（41602061）。DP 预览期间选择内部声音时，将 16 kHz 数字回声转换到原厂 44.1 kHz 编码输入，同时包含 DP 和安卓播放声音。系统录屏需获得麦克风权限；四通道采集中只保留数字回声两路，麦克风两路立即丢弃。选择麦克风与内部声音时保留原厂麦克风混音，结束录屏后释放回声采集。此功能的录屏音质受 16 kHz 回声采样率限制。

音频共享和功率显示需要给“DP-in窗口显示”授权 root。电池端总耗电按实时电压与电流绝对值的乘积计算，每秒采样并平滑显示。功率信息可见时采样，全屏、小窗全屏及进入后台时停止采样，恢复普通界面时重新采样。

需在 LSPosed 中禁用旧模块，启用新包名并勾选米联作用域。

米联入口结合 DP 类结构、参数与返回类型、功能字符串和调用关系定位，在目标进程启动时读取已安装 APK 的 DEX，完成匹配后复用方法引用。结构缺失或匹配到多个候选时显示具体诊断。已核对米联 `18.2.2.1.2609281717`（180020201）和 `18.1.2.2.2608192125`（180010202），其他版本需符合相同结构。Android 最低版本为 13。升级模块后，业务 Hook 在米联进程下次启动时生效；重载前应先拔出 DP 线，让旧进程正常关闭接收芯片。

上述两版米联的原厂签名 APK 可在 [Codeberg Releases](https://codeberg.org/jianchen/DpinWindow/releases) 附件中下载。

## 编译

### Debug 诊断版

Codeberg 预发布中的 `debug` APK 用于排查“Hook 未响应”。覆盖安装后保持原 LSPosed 作用域，先拔出 DP 线，再重新启动米联进程。打开应用点击“重连”，重现问题后点击标题旁的“导出诊断”，选择位置保存 TXT 报告。

报告包含设备型号、系统和相关应用版本、米联初始化阶段、服务绑定及本模块异常。记录保存在本机，通过系统文件选择器由用户导出。若没有目标进程 `HOOK_ATTACH` 记录，请同时提供 LSPosed 的模块日志。Debug 版与正式版使用相同包名和签名；正式更新入口仍指向最新正式 Release。

Debug 构建命令为 `./gradlew :app:assembleDebug`，输出位于 `app/build/outputs/apk/debug/app-debug.apk`。

`tests/DpinMethodsTest.java` 使用上述两版米联 APK 校验入口，并在内存中重命名混淆类和方法，验证定位结果；另检查回调缺失或存在多个候选时的错误报告。测试 APK 保存在本地。

### Release 构建

使用 JDK 17、Android SDK platform 37 / build-tools 36.0.0 和 Gradle 9.3.1。界面依赖 [Miuix 0.9.3](https://github.com/compose-miuix-ui/miuix)。

DEX 结构解析使用 [dexlib2 2.5.2](https://github.com/JesusFreke/smali)（BSD 3-Clause）。

签名后 APK 输出到 `dist/DpinWindow-<version>.apk`；R8 映射表位于 `app/build/outputs/mapping/release/mapping.txt`。

## 许可证

本项目采用 [Apache License 2.0](LICENSE)。
