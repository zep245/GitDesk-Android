# GitDesk – GitHub Desktop for Android

A small GitHub Desktop–style app for Android phones.

GitDesk can:

- Sign in with a GitHub token, or with the GitHub login page
- Clone your repositories (pick from a list or paste a URL)
- Show changed files with checkboxes
- Commit the files you choose, with a summary and a description
- See what changed in a file or a commit (red/green diff)
- Discard changes to a file, undo the last commit
- See the commit history
- Fetch, Pull and Push (Pull keeps your uncommitted changes safe)
- Branches: create, switch, merge, delete
- Pull requests and issues: list them and create new ones

Repositories are saved in the `GitDesk` folder on your phone (for example
`/storage/emulated/0/GitDesk`), so you can edit the files with any editor app.

## Get the app

Every push to `main` builds the APK with GitHub Actions.
Open **Releases**, download `GitDesk.apk`, and install it.
New builds install over the old one.

## Sign in

**Easiest: token.** On the sign-in screen tap **Create token on GitHub**
(the boxes `repo`, `workflow` and `read:user` are already ticked), tap
**Generate token**, copy it, and paste it into GitDesk.

**Or: browser sign-in** with your own OAuth App
(Settings → Developer settings → OAuth Apps, tick **Enable Device Flow**),
then paste its Client ID.

## Linux version

The `linux/` folder has GitDesk for Linux desktops: AppImages for
x86_64 and ARM64 that run on Ubuntu, Fedora, Arch and other distros.
See [linux/README.md](linux/README.md).

## Built with

Kotlin, Jetpack Compose, and [JGit](https://www.eclipse.org/jgit/).
