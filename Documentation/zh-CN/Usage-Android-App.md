<!--
title: Android 应用指南
section: Guides
order: 1
desc: Droidspaces Android 应用的每个界面：容器列表和菜单，rootfs 仓库，终端，服务管理和设置。
keywords: droidspaces, android, app, guide, containers, terminal, systemd, services, repository, settings, daemon, mode
-->

# Android 应用指南

打开应用就能看到**容器**列表。下拉可以刷新，右上角的齿轮打开[设置](#设置)。首次使用请先看[安装指南](./Installation-Android.md)。

## 容器

顶部状态卡显示后端版本、运行模式和容器运行数量。点**运行正常**可以展开内核、SELinux 和设备信息。没有 Root 权限或内核不支持时，点卡片可以重新检查权限或查看内核要求。

运行中的容器显示首个可用 IP 地址、CPU、内存和运行时间。已停止的容器显示网络模式、目录或镜像容量，启用了**开机自启动**也会标明。

点右上角的 **+**，选择**仓库**或**从文件安装**。如果后端尚未安装或可以升级，点列表上方的提示进入安装流程。

- 点容器名打开[容器详情](#容器详情)。已停止的容器也能查看。
- 点**启动**后会打开实时日志。操作结束后即可关闭。
- 点**终端**进入 Shell。已有会话时，点**恢复**回到原来的会话。

长按列表中的容器，或在列表或详情页点 **⋮** 打开菜单：

- **重新启动**和**停止**：仅在容器运行时显示，操作时会打开实时日志。
- **Anland** 或 **Termux:X11**：打开随容器一起启动的图形界面。
- **查看日志**：查看上次操作的输出。
- **编辑容器配置**：与安装时相同的表单。上面的每项设置都在[容器设置](./Features.md)中有说明。改动在下次启动时生效。
- **迁移至稀疏镜像**：把目录形式的容器转换为 ext4 镜像文件。
- **调整稀疏镜像容量**：修改镜像容器的上限。
- **将容器导出为 tar 归档包**：把 rootfs 及其设置打包成可在另一台手机上安装的 `.tar.gz`。除非你选择包含环境变量，否则它们会被排除，因为其中常常含有敏感信息。
- **卸载容器**：如果容器正在运行则先停止，然后删除其 rootfs 和设置。你需要输入容器名确认。残留内容见[卸载](./Uninstallation.md)。

### 仓库

<p align="center">
  <img src="../resources/gallery/05-repository.png" width="30%">
</p>

这里列出了为 Droidspaces 构建的发行版，并按你设备的架构过滤。可以按名称搜索。**下载** 会把 tarball 下载到你的下载文件夹，并在卡片上显示进度；完成后会有通知，按钮会变成 **安装**。下载失败会出现 **重试** 按钮；之前下载过的 tarball 会在下次打开该面板时被识别。

面板顶部的 **管理仓库** 让你订阅其他发布 `rootfs.json` 的源。值得添加的是 Linux Containers 镜像，它提供官方仓库没有构建的发行版和版本：

```
https://raw.githubusercontent.com/Droidspaces/linuxcontainers-mirror/refs/heads/main/rootfs.json
```

### 从文件安装

从手机存储中选择一个 `.tar.xz` 或 `.tar.gz` 的 rootfs 归档。从 Droidspaces 导出的容器会带上其设置，并自动填入向导，之前会有一个警告页供你检查。其他任何 rootfs tarball 也可以，只要它带有 init 系统。

### 设置向导

<p align="center">
  <img src="../resources/gallery/16-wizard-name.png" width="30%">
  <img src="../resources/gallery/17-wizard-config.png" width="30%">
  <img src="../resources/gallery/18-wizard-network.png" width="30%">
</p>
<p align="center">
  <img src="../resources/gallery/19-wizard-limits.png" width="30%">
  <img src="../resources/gallery/20-wizard-storage.png" width="30%">
  <img src="../resources/gallery/21-wizard-summary.png" width="30%">
</p>

先填名称和主机名，然后是配置表单，接着是存储，最后是概要。[安装指南](./Installation-Android.md#设置向导)逐步介绍了整个过程，[容器设置](./Features.md)解释了每个开关。

## 容器详情

可以查看主机名和保存的配置，点**编辑容器配置**即可修改。容器运行时还会显示运行时间、IP 地址、CPU 和内存用量。

- **选择用户**：选择账号后点**复制登录命令**，即可在 Termux 等终端里使用该用户的 `droidspaces enter` 命令。
- **磁盘占用**：显示镜像内文件系统的已用空间和总容量。这一行可见时每两秒刷新一次。删除文件后，镜像内的空间可以重新使用，手机上的镜像文件不一定会随之缩小。
- **Init 系统**：点 **管理** 控制服务。具体内容取决于 init 系统。

### 管理服务

<p align="center">
  <img src="../resources/gallery/11-systemd-services.png" width="30%">
</p>

**Systemd：** 列表显示每个单元及其状态，并可按全部、已启用、已禁用、已屏蔽、静态或异常状态的单元筛选。每个单元都可以启动、停止、重启、启用、禁用或屏蔽，**查看日志** 会显示其 journal。**检查单元** 会打开单元属性、依赖关系和 `systemctl status` 输出，**编辑覆盖配置** 可以为它写入 drop-in，这样无需在容器里使用文本编辑器就能修改服务设置。

**OpenRC**、**OpenWrt (procd)** 和 **runit** 会得到相同的列表，支持启动、停止、重启、启用和禁用，OpenWrt 上还支持重载，runit 上还有一个开机运行开关，用于添加或删除该服务的 `down` 文件。

## 终端

<p align="center">
  <img src="../resources/gallery/12-terminal.png" width="30%">
  <img src="../resources/gallery/22-terminal-settings.png" width="30%">
</p>

点键盘按钮旁的菜单，打开**终端会话**。

- **切换会话**：点列表中的 `用户@主机名`。每个会话都有编号，当前会话会显示为选中状态。
- **新建会话**：选择用户，打开新的 Shell。如果只有 root 用户，会直接进入。
- **管理**：可逐个关闭会话。点**完成**返回列表。

离开终端、切换应用或息屏时，会话仍在后台运行。通知栏提供退出按钮和唤醒锁开关。

双指缩放可调整当前会话的字号。轻触终端可打开键盘。启用鼠标跟踪的 TUI 会把轻触当作鼠标点击，此时可用顶栏的键盘按钮。

- **退格**：点 **⌫** 删除光标左侧的字符，长按连续删除。
- **组合键**：点 Ctrl、Alt 或 Shift 后再按其他键。连续按方向键时，Shift 会保持选中。再点一次修饰键可取消，长按可锁定。
- **更多按键**：在方向键上上滑可触发 Page Up、Home、Page Down 或 End。点 **More** 或在上面左滑可切换到第二层，使用 F1 到 F12、Insert 和 **Back**。

在**设置**的**终端**页面可以设置字体、初始字号、仅对终端生效的深色模式、关闭会话前的确认提示和**轻触即可打开键盘**。

**字体系列**默认使用 HarmonyOS Sans SC Medium，图标由 Symbols Nerd Font Mono 补齐。英文占一格，汉字和全角标点占两格。也可以选择 JetBrains Mono Nerd Font 或导入等宽字体。

## 设置

<p align="center">
  <img src="../resources/gallery/14-requirements-check.png" width="30%">
</p>

**外观**

- **明暗模式**：选择**跟随系统**、**浅色**或**深色**。可以单独开启**深色时使用纯黑背景**和**增强对比度**。
- **强调色**：选择预设配色，或点滴管图标后拖动色相滑块。Android 12 及以上还可以**从壁纸取色**。
- **容器列表**：调整**行间留白**，选择是否**显示 IP 地址**、**显示资源和存储信息**。示例行会实时预览调整效果。这些开关只影响首页。
- **恢复默认外观**：重置界面配色和列表布局。

**终端**和**语言**是设置里的独立入口。终端字体和字号在**终端**中调整。

**后端**

- **设备信息**：展开查看后端版本和模式、内核、SELinux 状态、Android 版本、架构和支持的 ABI。
- **重新安装后端**：重新写入二进制和启动模块。如果主页报告后端已损坏，就用它。
- **守护进程模式**：默认开启。后端作为系统守护进程在开机时启动，位于 root shell 之外，从而绕过 Magisk 和 APatch 加在 root shell 上的 seccomp 过滤器。保持开启；修改后需要重启。
- **将 Droidspaces 集成到系统路径中**：通过启动模块把 `droidspaces` 放到每个 root shell 的 `PATH` 中，这样你可以直接输入 `droidspaces`，而不必输入 `/data/local/Droidspaces/bin/droidspaces`。请阅读开关上的警告：在基于 OverlayFS 的模块系统上会导致无限重启。
- **自启动优先级**：设置了开机自启动的容器的启动顺序。拖动即可调整。网关容器要排在使用它做路由的容器之上。
- **要求**：列出 Droidspaces 所需的内核选项，并提供一个供内核构建者使用的复制按钮；**检查要求** 会针对当前运行的内核执行全部探测。

**关于**

- **检查应用更新**：在容器列表上方提示新版本。
- **生成错误报告** 会把日志和设备信息收集到一个文件中，方便附在 issue 里。

**实验性**：仅当 ROM 是 32 位而内核是 64 位时，才会显示 **使用 64 位后端**，它会把后端切换到 64 位版本。

**关于 Droidspaces**：版本、开发者、源码链接、Telegram 频道和贡献者。

## 数据在哪里

后端创建的所有内容都在 `/data/local/Droidspaces` 下：二进制在 `bin/`，每个容器的 rootfs 或镜像及其 `container.config` 在 `Containers/<name>/`，日志在 `Logs/`。应用只读写这里；卸载应用不会影响它，守护进程会继续运行。

---

上一页：[Linux 安装](./Installation-Linux.md) | 下一页：[容器设置](./Features.md)
