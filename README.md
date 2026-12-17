# 倒车影像 App（UVC 采集卡 + 视频信号自动检测）

一块 Android 12 车机/开发板用的倒车影像 App。接好 MS2107/MS2109 类 UVC 采集卡后：

- 挂倒挡 → 摄像头得 12V → 采集卡画面出现 → App 自动全屏显示画面 + 停车辅助线
- 松挡 → 画面消失 → 自动回到"等待倒车信号"待机界面

## 一、编译（在装有 Android Studio 的电脑上）

1. 安装 **Android Studio**（Hedgehog 2023.1 或更新），首次启动会自带 JDK 17。
2. `File → Open`，选择本 `ReverseCam` 文件夹。
3. 等待 Gradle 同步（首次会联网下载依赖，包括 AUSBC 库，需能访问 jitpack.io）。
4. 顶部菜单 `Build → Generate Signed Bundle / APK` 或直接用 `Build → Build APK(s)`。
   - 调试用：`Build → Build APK(s)`，产物在 `app/build/outputs/apk/debug/app-debug.apk`。
5. 把 APK 拷到板子安装（见下）。

> 无法访问 jitpack.io？用手机热点或配置代理后重新同步。依赖只有一处：
> `com.github.jiangdongguo.AndroidUSBCamera:libausbc:3.3.3`

## 二、安装到开发板

```bash
adb connect 192.168.1.10:5555
adb -s 192.168.1.10:5555 install -r app-debug.apk
```

首次打开会请求通知权限（保活用），点允许。

## 三、使用

1. 打开 App → 进入设置页：
   - **信号阈值**：默认 6.0，按你的采集卡调（见"调阈值"）。
   - **显示倒车辅助线**：默认开。
   - **显示调试信息**：调阈值时打开，屏幕左上角会显示实时 score。
   - **开机自启动**：默认开，配合 BOOT_COMPLETED 自动进入倒车界面。
2. 点"启动常驻服务并进入倒车界面"。
3. 挂倒挡测试：摄像头得电出画面后应自动显示。

## 四、调阈值（关键）

App 靠"画面亮度离散度"判断有无信号：

- 无信号（蓝屏/黑屏）→ 画面几乎纯色 → score 很低（通常 < 3）
- 有真实画面 → 明暗细节多 → score 明显高（通常 > 10）

打开"显示调试信息"，分别观察：
- 挂倒挡有画面时的 score（记为 A）
- 无信号待机时的 score（记为 B）

把阈值设在 **B 和 A 之间**（例如 B=2、A=15，取 6~8）。这样既能可靠识别，又不会误触发。

> 如果你的采集卡无信号时输出的是滚动彩条而非纯色，score 可能偏高。此时改用 GPIO 检测方案更稳（见代码注释）。

## 五、已知限制与取舍

| 项 | 说明 |
|---|---|
| 信号检测 vs GPIO | 信号检测免接线，但依赖采集卡"无信号时画面为纯色"。若你的采集卡无信号时噪点很多，可能误判，需调高阈值或改 GPIO |
| 常驻前台 | 为保证能随时检测，App 需常驻前台（不能退到后台被冻结）。这是车机倒车 App 的常态 |
| 辅助线 | 通用示意线，非按你的车型标定，仅作参考 |
| 无音频 | 倒车摄像头一般无麦克风，代码里已关闭音频采集避免打开失败 |

## 六、代码结构

| 文件 | 作用 |
|---|---|
| `ReverseActivity.kt` | 主界面，继承 AUSBC 的 CameraActivity，注册帧回调 |
| `SignalDetector.kt` | NV21/RGBA 帧亮度离散度检测算法 |
| `ParkingGuideView.kt` | 倒车辅助线绘制 |
| `MainActivity.kt` | 设置与控制界面 |
| `KeepAliveService.kt` | 前台保活服务 |
| `BootReceiver.kt` | 开机自启 |
| `Prefs.kt` | 配置存储 |
