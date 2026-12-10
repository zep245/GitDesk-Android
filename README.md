# GitDesk – GitHub Desktop for Android

A small GitHub Desktop–style app for Android phones.

Version 1 can:

- Sign in with the GitHub login page (OAuth device flow)
- Clone your repositories (pick from a list or paste a URL)
- Show changed files with checkboxes
- Commit the files you choose
- Fetch, Pull and Push

Repositories are saved in the `GitDesk` folder on your phone (for example
`/storage/emulated/0/GitDesk`), so you can edit the files with any editor app.

## Get the app

Every push to `main` builds the APK with GitHub Actions.
Open **Releases**, download `GitDesk.apk`, and install it.
New builds install over the old one.

## First-time sign-in setup

1. On GitHub: **Settings → Developer settings → OAuth Apps → New OAuth App**.
2. Name: `GitDesk`. Homepage URL and Callback URL: `https://github.com` (any URL works).
3. Click **Register application**.
4. Tick **Enable Device Flow** and click **Update application**.
5. Copy the **Client ID**.
6. Open GitDesk, paste the Client ID, and tap **Sign in with GitHub**.

## Built with

Kotlin, Jetpack Compose, and [JGit](https://www.eclipse.org/jgit/).
