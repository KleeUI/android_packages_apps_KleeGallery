# Klee 图库

应用包名为 `org.kleeui.gallery`，支持 Android 11 及以上版本。

## 构建和验证

在 Windows 上使用 JDK 21、Android SDK Platform 36 和 Android SDK Build Tools 构建。脚本从 `ANDROID_SDK_ROOT`、`ANDROID_HOME` 和 `%LOCALAPPDATA%\Android\Sdk` 查找 SDK，也可通过 `-SdkPath` 指定。

```powershell
pwsh -File ./build.ps1
adb install -r ./build/klee-gallery.apk
```

安装后从启动器打开图库并授权照片和视频访问，检查照片列表、相册和图片预览。APK 使用本机调试证书，构建产物位于 `build/`。

## ROM 模块

KleeUI 的公共构建清单将本仓库同步到 `packages/apps/KleeGallery`。继承 `vendor/klee/build/product/common.mk` 的产品会预装 `KleeGallery`，由模块声明替换 `Gallery2`。APK 安装在 `/product/app/KleeGallery/`。可用 `m KleeGallery` 单独编译。
