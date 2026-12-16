# Manual steps for the deploy workflow (for Claude computer use)

Context: PR #319 adds `.github/workflows/deploy.yml`. Everything that could be done by script is done. Two things remain that need a signed-in browser. Never write a secret into this file, a commit, a chat message or a log. Stop and hand over to the human at every login, 2FA, passkey, security key or GitHub "sudo mode" password prompt.

## Step 1. Let the Mac mini runner serve srcfl/ftw-app (GitHub org admin)

- Machine/browser: any browser signed in to GitHub as an owner of the `srcfl` organization (Hampus: `wachtelhund`).
- URL: https://github.com/organizations/srcfl/settings/actions/runner-groups
- Click the group that contains runner `mac-mini-m4` (normally **Default**).
- Under **Repository access** choose **Selected repositories**, click the gear, and tick exactly: `ftw-app`, `ftw-cloud`, `ftw-webapp`, `srcful-flutter-app` (these already have work folders on the runner). Keep any other repository that is already ticked. Click **Save**.
- Tick **Allow public repositories** (under Workflow access). Click **Save**.
- Stop for the human: GitHub sudo-mode / passkey prompt.
- Verify: reload the page; both settings are still set and runner `mac-mini-m4` shows **Idle**. Then open https://github.com/srcfl/ftw-app/settings/actions, and under **Fork pull request workflows from outside collaborators** make sure **Require approval for all outside collaborators** is selected (change and Save if not).
- Do NOT start the Deploy workflow to test it: it releases to production.

## Step 2. Cloudflare token for the web deploy (Sourceful Labs account)

- Browser: signed in to https://dash.cloudflare.com with the **Sourceful Labs** account (not Hampus's personal wachtelbruno@gmail.com account). Stop for the human at login/2FA.
- URL: https://dash.cloudflare.com/profile/api-tokens
- Click **Create Token**, then **Get started** next to **Create Custom Token**.
- Token name: `ftw-app deploy (mac-mini)`.
- Permissions: first dropdown **Account**, second **Workers Scripts**, third **Edit**. Add nothing else.
- Account Resources: **Include**, **Sourceful Labs** account (the one that owns the worker `ftw-webapp`).
- Click **Continue to summary**, then **Create Token**. The token is shown once: keep it in the clipboard only (placeholder below: `<TOKEN>`).
- Account ID: open https://dash.cloudflare.com, go to **Workers & Pages**, copy **Account ID** from the right-hand panel (placeholder `<ACCOUNT_ID>`).
- Put them on the Mac mini, in the builder account, from a terminal on Hampus's MacBook (it can ssh to `mac-mini`). Type the values at the prompts; do not paste them into the command line or chat:

  ```bash
  ssh mac-mini
  read -rs CF_TOKEN; read -r CF_ID
  printf 'CLOUDFLARE_API_TOKEN=%s\nCLOUDFLARE_ACCOUNT_ID=%s\n' "$CF_TOKEN" "$CF_ID" | sudo -n -u builder /bin/sh -c 'umask 077; cat > /Users/builder/.ftw/deploy/cloudflare.env'
  unset CF_TOKEN CF_ID
  ```
- Verify: `sudo -n -u builder ls -l /Users/builder/.ftw/deploy/cloudflare.env` shows `-rw-------` owned by builder. Then in the Cloudflare dashboard open **Workers & Pages → ftw-webapp → Settings**: it exists on this account.
- Same page, **Build** section: if a Git repository is connected, click **Disconnect** (two publishers must not exist; the workflow deploys with `wrangler deploy`). Do this only once the account is confirmed; the website keeps running.

## What is already in place (do not redo)

- Android upload key and password, Play service account (verified: it can open an edit for `energy.ftw.app`), App Store Connect key, Apple Distribution certificate and the five App Store profiles are installed for the `builder` account on the Mac mini.
- GitHub Environment `production` exists and only allows branch `main`.
