
![poster](https://raw.githubusercontent.com/deltazefiro/ImageHost/master/amarok-169-poster.png)

# Amarok-Hider

[![](https://img.shields.io/visual-studio-app-center/releases/version/deltazefiro/Amarok/2e57e3f726f6bdf0b9bd5e3791bd2c5d1ab1dbe2?color=blue&label=AppCenter)](https://install.appcenter.ms/users/deltazefiro/apps/amarok/distribution_groups/public) 
[![](https://img.shields.io/github/v/release/deltazefiro/Amarok-Hider?label=GithubRelease)](https://github.com/deltazefiro/Amarok-Hider/releases) 
[![](https://img.shields.io/f-droid/v/deltazero.amarok.foss?color=blue)](https://f-droid.org/zh_Hans/packages/deltazero.amarok.foss/) 
[![](https://img.shields.io/endpoint?url=https://apt.izzysoft.de/fdroid/api/v1/shield/deltazero.amarok.foss&color=orange)](https://apt.izzysoft.de/fdroid/index/apk/deltazero.amarok.foss) 

🌐 [ENGLISH](https://github.com/deltazefiro/Amarok-Hider) | **简体中文**


## Amarok 是什么？

Amarok 是一款轻量级隐私保护工具，一键隐藏你的隐私文件和应用。

> 在我们设备中可能会存在一些私密文件与应用程序。尽管这些内容并非机密资料，但在工作环境中可能并不适宜出现。使用加密工具对其进行加密显得有些杀鸡焉用牛刀，且加密大文件和应用程序所需的时间往往是无法接受的。

Amarok 的设计理念为不对文件与应用进行复杂加密，而是进行“隐藏”：
- Amarok 通过混淆文件名以及文件头部，改名文件并使文件“损坏”无法打开，从而达到隐藏的目的。
- Amarok 通过停用应用等方式，使它们在启动器与系统菜单中不可见，从而隐藏应用。

**<u>请注意：Amarok 并非加密程序，而只是隐藏程序！请勿使用 Amarok 保护重要文件！</u>**

## 功能 & 特点
- **简单易用**: 文件应用，一键隐藏。
- **高速大文件隐藏**: 只混淆文件名和文件签名，文件大小并不影响隐藏速度。
- **免 Root 应用隐藏**: 从桌面隐藏应用程序。目前支持 Root、Shizuku、Dhizuku 和 DSM 模式。
- **老板键**: 在紧急情况下使用浮动按钮隐藏应用和文件。
- **快捷开关**: 控制中心开关，无需打开应用即可隐藏。
- **赏心悦目的界面**: 简洁干净的 Material3 设计。


## 使用文档
[![](https://img.shields.io/badge/Amarok%E4%BD%BF%E7%94%A8%E6%96%87%E6%A1%A3-%E7%82%B9%E5%87%BB%E6%9F%A5%E7%9C%8B-brightgreen)](https://deltazefiro.github.io/Amarok-doc/)  


### 用拨号盘打开单个应用

1. 在应用可见时打开「设置需要隐藏的应用」，勾选目标应用，点「设置拨号码」。
2. 为它设置独立的 4–12 位数字。可在原处修改或清除，取消勾选应用也会清除号码。
3. 隐藏后，在支持 Android 暗码的系统拨号盘输入 `*#*#数字#*#*`。输完最后一个星号即可，**不要按拨出**。如果启用了应用锁，请先完成验证。锁屏后是否重新隐藏取决于自动隐藏设置。

`262765` 保留给 Amarok 主界面。拨号码会经过系统拨号盘，可能与厂商暗码冲突，请勿使用真实密码。拨号码不会随配置导出。

## 下载
[![](https://img.shields.io/visual-studio-app-center/releases/version/deltazefiro/Amarok/2e57e3f726f6bdf0b9bd5e3791bd2c5d1ab1dbe2?color=blue&label=AppCenter)](https://install.appcenter.ms/users/deltazefiro/apps/amarok/distribution_groups/public) (推荐)  
[![](https://img.shields.io/github/v/release/deltazefiro/Amarok-Hider?label=GithubRelease)](https://github.com/deltazefiro/Amarok-Hider/releases)  
[![](https://img.shields.io/f-droid/v/deltazero.amarok.foss?color=blue)](https://f-droid.org/zh_Hans/packages/deltazero.amarok.foss/) (FOSS)  
[![](https://img.shields.io/endpoint?url=https://apt.izzysoft.de/fdroid/api/v1/shield/deltazero.amarok.foss&color=orange)](https://apt.izzysoft.de/fdroid/index/apk/deltazero.amarok.foss)  (FOSS) (测试通道)  


## 截图

![Screenshot](https://raw.githubusercontent.com/deltazefiro/ImageHost/master/amarok-169-1.png)
![Screenshot](https://raw.githubusercontent.com/deltazefiro/ImageHost/master/amarok-169-2.png)
![Screenshot](https://raw.githubusercontent.com/deltazefiro/ImageHost/master/amarok-169-3.png)
![Screenshot](https://raw.githubusercontent.com/deltazefiro/ImageHost/master/amarok-169-4.png)


## 参与开发
Thank you for dedicating your time in contributing to this project!
Contributions in all forms are welcomed, including reporting bugs, proposing new features, performing language translations, and submitting code development PRs.

We use [weblate](https://hosted.weblate.org/engage/amarok-hider/) for translations.  

<a href="https://hosted.weblate.org/engage/amarok-hider/">
<img src="https://hosted.weblate.org/widgets/amarok-hider/-/multi-auto.svg" alt="Translation status" />
</a>


## 感谢

- [aistra0528/Hail](https://github.com/aistra0528/Hail), for providing code reference for the app hider.
- [Icongeek26](https://www.flaticon.com/authors/icongeek26) & 
[Freepik](), for the icons
- [Jetbrains](https://www.jetbrains.com/community/opensource/#support), provides IDE support for open source projects
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku)
- [iamr0s/Dhizuku](https://github.com/iamr0s/Dhizuku)
- [kizitonwose/Calendar](https://github.com/kizitonwose/Calendar)

... 以及所有的[贡献者](https://github.com/deltazefiro/Amarok-Hider/graphs/contributors)！  


## 免责声明

<u>**请您切勿将 Amaork 用于重要文件或应用的隐藏。**</u>  
<u>**您使用 Amaork 导致的一切损失和后果均由您自行承担。**</u>