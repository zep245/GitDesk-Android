# GitDesk for Linux

The desktop version of GitDesk, a GitHub Desktop–style Git client.
It uses the same git and GitHub code as the Android app.

## Download

Open **Releases** and pick the newest **"GitDesk for Linux"** build:

| File | For |
|---|---|
| `GitDesk-x86_64.AppImage` | Normal PCs and laptops (Intel / AMD) |
| `GitDesk-aarch64.AppImage` | ARM64 computers (Raspberry Pi 4/5 with 64-bit OS, ARM laptops) |

One file works on Ubuntu, Fedora, Arch, Debian, openSUSE and others.
Java is inside, so you don't need to install anything.

## Run

```bash
chmod +x GitDesk-x86_64.AppImage
./GitDesk-x86_64.AppImage
```

If it says something about **FUSE**, run it like this instead:

```bash
./GitDesk-x86_64.AppImage --appimage-extract-and-run
```

## Features

- Sign in with a GitHub token (or your own OAuth App)
- Clone from your GitHub list or a URL, or add a repository already on your computer
- Changed files with checkboxes, red/green diff on the right
- Commit with summary and description, undo last commit, discard changes
- Fetch, Pull (keeps your uncommitted changes safe), Push
- Branches: create, switch, merge, delete
- History with the diff of every commit
- Pull requests and issues: list and create
- Show in file manager, open in terminal, open on GitHub
- Dark and light theme

Settings (and your token) are saved in `~/.config/gitdesk/config.properties`, readable only by you.
New clones go to `~/GitDesk` unless you choose another folder.

## Build it yourself

Needs Java 17 and Gradle 8.

```bash
mkdir -p linux/src/main/resources
python3 linux/packaging/make-icon.py linux/src/main/resources/gitdesk.png
gradle -p linux run                         # start it
gradle -p linux fatJar -Parch=x64           # or -Parch=arm64
```
