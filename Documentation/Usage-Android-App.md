<!--
title: Android app guide
section: Guides
order: 1
desc: Every screen in the Droidspaces Android app: the container list and menu, the rootfs repository, the terminal, service management and Settings.
keywords: droidspaces, android, app, guide, containers, terminal, systemd, services, repository, settings, daemon, mode
-->

# Android app guide

The app opens on **Containers**. Pull down to refresh. The gear opens [Settings](#settings). If you have not installed a container yet, start with the [installation guide](Installation-Android.md).

## Containers

The status card shows the backend version, operating mode and number of running containers. Tap **Ready** to see the kernel, SELinux status and device details. If root access or kernel support is missing, the card offers the relevant action.

Running containers show the first available IP address, CPU, memory and uptime. Stopped ones show the network mode, directory or image storage and whether **Run at Boot** is on.

Tap **+** at the top to open the **Repository** or **Install from file**. A missing backend or an available backend update has its own installation link above the list.

- Tap the container name to see [details](#container-details), even when it is stopped.
- **Start** opens the live log. Close it when the operation finishes.
- **Terminal** opens a shell. **Restore** returns to an existing session.

Long press a container in the list, or tap **⋮** in the row or on its details screen, to open the menu:

- **Restart** and **Stop** appear while the container is running. Both open a live log.
- **Anland** or **Termux:X11** opens the display the container started with.
- **View logs** shows the output of the last operation.
- **Edit Container Configuration**: the same form as at install time. Every setting on it is explained in [container settings](Features.md). Changes apply at the next start.
- **Migrate to a sparse image**: converts a directory container to an ext4 image file.
- **Resize the sparse image**: changes the ceiling of an image container. It replaces Migrate on image containers.
- **Export container as tarball**: packs the rootfs and its settings into a `.tar.gz` you can install on another phone. A container with environment variables gets a dialog first: leave **Include environment variables** off for archives you share, since they often hold secrets.
- **Uninstall Container**: deletes the container and all its data. You type the name to confirm. See [uninstallation](Uninstallation.md) for what stays behind.

### Repository

<p align="center">
  <img src="resources/gallery/05-repository.png" width="30%">
</p>

A list of distributions built for Droidspaces, filtered to your device's architecture. Search by name. **Download** fetches the tarball into your Downloads folder and shows progress on the card; a notification tells you when it is done, and the button turns into **Install**. A download that fails gets a **Retry** button, and a tarball downloaded earlier is recognised the next time you open the sheet.

**Manage Repositories** in the sheet's header lets you subscribe to other feeds that publish a `rootfs.json`. The Linux Containers mirror is the one worth adding, for distributions and versions the official repository does not build:

```
https://raw.githubusercontent.com/Droidspaces/linuxcontainers-mirror/refs/heads/main/rootfs.json
```

### Install from file

Picks a `.tar.xz` or `.tar.gz` rootfs archive from the phone's storage. A container exported from Droidspaces carries its settings and they are filled into the wizard, with a warning page first so you can review them. Any other rootfs tarball works too, as long as it has an init system.

### The setup wizard

<p align="center">
  <img src="resources/gallery/16-wizard-name.png" width="30%">
  <img src="resources/gallery/17-wizard-config.png" width="30%">
  <img src="resources/gallery/18-wizard-network.png" width="30%">
</p>
<p align="center">
  <img src="resources/gallery/19-wizard-limits.png" width="30%">
  <img src="resources/gallery/20-wizard-storage.png" width="30%">
  <img src="resources/gallery/21-wizard-summary.png" width="30%">
</p>

Name and hostname, then the configuration form, then storage, then a summary. The [installation guide](Installation-Android.md#the-setup-wizard) walks through it, and [container settings](Features.md) explains every toggle.

## Container details

The hostname and saved configuration are available even before you start a container. **Edit Container Configuration** opens the full form. When the container runs, the page also shows uptime, IP addresses, CPU and RAM.

- **Disk Usage**: used and total space in the image's filesystem. The reading refreshes every two seconds while visible. Deleting files frees space inside the image even if the image file on the phone stays the same size.
- **Select User**: choose an account and tap **Copy login** to get a `droidspaces enter` command for that user on the clipboard, for use in Termux or any other terminal app.
- **Systemd**, **OpenWrt**, **OpenRC** or **runit**: the init system found in the container. Tap **Manage** to control its services. **Not Available** means none of the four was found.

### Managing services

<p align="center">
  <img src="resources/gallery/11-systemd-services.png" width="30%">
</p>

The services in the container, filterable and searchable. Systemd has the filters **Running**, **Enabled**, **Disabled**, **Abnormal**, **Static**, **Masked** and **All**; swipe to move between them. The other init systems have fewer.

- **Start** or **Stop**: starts or stops the service. A masked systemd unit shows **Unmask** instead.
- **Enable** or **Disable**: whether it starts with the container. Static systemd units have no such button.
- **Menu**: the actions below, which depend on the init system.

Systemd's menu:

- **Restart service**: while it runs.
- **Mask service**: stops it from being started at all, until you unmask it.
- **Inspect unit**: the unit's properties, dependencies and `systemctl status` output.
- **View logs**: the unit's journal. Pick how many lines.
- **Edit override**: writes a drop-in for the unit, so you can change a service's settings from the phone without a text editor in the container. Restart the unit to apply it.

On **OpenRC** the menu has **Restart service** while it runs. **OpenWrt** has **Restart service** and **Reload service**. **runit** has **Restart service** while it runs and **Toggle run-at-boot**, which adds or removes the service's `down` file.

## Terminal

<p align="center">
  <img src="resources/gallery/12-terminal.png" width="30%">
  <img src="resources/gallery/22-terminal-settings.png" width="30%">
</p>

Tap the menu beside the keyboard button to open **Terminal sessions**.

- **Switch**: tap a numbered `user@hostname` entry. The current session is selected.
- **New session**: choose a user to open another shell. If root is the only user, the shell opens immediately.
- **Manage**: close individual sessions. Tap **Done** to return to the list.
- **Notification**: sessions run in a foreground service, so they survive leaving the screen, switching apps and the screen turning off. **EXIT** ends every session, and tapping **Wake lock: OFF** turns it **ON**, which keeps the CPU running while the screen is off.
- **Pinch**: zooms the text of that session.
- **Tap**: opens the keyboard in a normal shell. A TUI that has mouse tracking on owns the tap, so it arrives as a mouse click and does not raise the keyboard; the keyboard button in the top bar is always available for those sessions. With **Open Keyboard On Tap** turned off, a tap only moves the cursor.
- **Extra keys**: tap **⌫** to delete to the left of the cursor or hold it to keep deleting. Swipe up on an arrow for Page Up, Home, Page Down or End. Tap **More**, or swipe left on it, for F1 to F12, Insert and **Back**.
- **Modifiers**: tap Ctrl, Alt or Shift to apply it to the next key. Shift stays on across repeated arrow keys. Tap the modifier again to cancel, or hold it to lock it.

**Settings**, **Terminal** holds the terminal's own settings:

- **Font family**: HarmonyOS Sans SC Medium by default, with Symbols Nerd Font Mono for icons. Latin letters occupy one column and Chinese characters and fullwidth punctuation occupy two. You can also select JetBrains Mono Nerd Font or import a monospace font.
- **Font size**: the starting text size for new sessions.
- **Terminal Dark Mode**: dark colours for the terminal page only.
- **Confirm Before Closing**: asks before closing a terminal session.
- **Open Keyboard On Tap**: turn it off when you work in an editor.

## Settings

<p align="center">
  <img src="resources/gallery/14-requirements-check.png" width="30%">
</p>

**Appearance**

- **Color mode**: follow the **System** or choose **Light** or **Dark**. **Pure black in dark mode** and **High contrast** are separate switches.
- **Accent Color**: pick a palette or use the eyedropper and drag the hue slider. Android 12 and newer also offer **Use wallpaper colors**.
- **Container list**: adjust **Row spacing**, **Show IP addresses** and **Show resource and storage details**. The sample row previews the changes. These switches affect the list only.
- **Reset appearance** restores the default palette and list layout.

**Terminal** and **Language** are separate entries in Settings. Terminal fonts and text size have their own controls.

**Backend**

- **Device information**: expand to see backend version and mode, kernel, SELinux status, Android version, architecture and supported ABIs.
- **Reinstall Backend**: writes the binaries and the boot module again. Your containers and their settings are kept.
- **Daemon Mode**: on by default. The backend runs as a system daemon started at boot, outside the root shell, which gets past the seccomp filter Magisk and APatch put on root shells. Leave it on; changing it needs a reboot.
- **Integrate Droidspaces to the system path**: puts `droidspaces` on the `PATH` of every root shell through the boot module, so you can type `droidspaces` instead of `/data/local/Droidspaces/bin/droidspaces`. Needs a reboot. Read the warning on the toggle: on OverlayFS-based module systems it causes a boot loop.
- **Auto Boot Priority**: the order in which containers with **Run at Boot** start, top to bottom. Drag to reorder. A gateway container goes above the containers that route through it.
- **Requirements**: lists the kernel options Droidspaces needs, with **Copy** for kernel builders, and **Check Requirements** runs every probe against the running kernel.

**About**

- **Check for app updates** looks for a new release on GitHub when the app opens, and shows it above the container list. It is off until you turn it on.
- **Generate a bug report** collects logs and device information into one file to attach to an issue.

**Experimental**: **Use the 64-bit backend** appears only when the OS is 32-bit on a 64-bit kernel, and switches to the 64-bit backend and 64-bit rootfs images.

**About Droidspaces** shows the version, the developer, links to the source and the Telegram channel, and the contributors.

## Where the data is

Everything the backend creates is under `/data/local/Droidspaces`: the binaries in `bin/`, each container's `container.config`, and its rootfs or image unless you chose another folder at install, in `Containers/<name>/`, and logs in `Logs/`. The app only reads and writes there; uninstalling the app does not touch it, and the daemon keeps running.

## If something goes wrong

- **Reinstall Backend** in **Settings** is safe to try first. Your containers stay.
- **View logs** in the **⋮** menu shows the output of its last start or stop. The backend's full log for it is `/data/local/Droidspaces/Logs/<name>/log`, and the daemon's is `Logs/droidspacesd.log`.
- [Troubleshooting](Troubleshooting.md) goes from the error you see to the fix.

---

Previous: [Linux installation](Installation-Linux.md) | Next: [Kernel configuration](Kernel-Configuration.md)
