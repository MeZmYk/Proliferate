# Publishing Proliferate on GitHub (step by step)

> **Update 2026-12-10:** `E:\Proliferate` is now both the GitHub folder AND the working folder (the old `Desktop\MTGsimV2` is only a backup). There is nothing to sync any more: work happens here, and GitHub Desktop shows what changed. `.gitignore` keeps backups, builds, the Forge engine, personal decks and `releases\` (the packaged zips) off GitHub.


This guide is for the owner. It assumes Windows, **GitHub Desktop**, and what you already have:

- the GitHub account **cmiles7888**,
- the repository **cmiles7888/Proliferate** (Private for now, created empty),
- a clone of it at **E:\Proliferate** (it holds only a hidden `.git` folder so far),
- your working folder, **Desktop\MTGsimV2**. It stays your working folder: you keep building and testing there. A
  script copies the publishable files into E:\Proliferate whenever you want to publish.

The app already knows where its updates come from: `release.properties` in MTGsimV2 says
`repo=cmiles7888/Proliferate`. Until you finish step 3 it shows "Updates not set up yet". While the repository is
private it shows "Updates not available yet". Neither is an error.

---

## Part 1: One-time setup

### 1. Protect your GitHub account
1. On github.com click your picture (top right), then **Settings**, then **Password and authentication**.
2. Under **Two-factor authentication** click **Enable two-factor authentication**. Use an authenticator app (or a
   passkey) and **save the recovery codes** somewhere safe.

### 2. Check that GitHub Desktop has the clone
1. Open **GitHub Desktop**. Top left, **Current repository** should say **Proliferate**. If it doesn't, use
   **File → Add local repository…**, choose **E:\Proliferate**, then click **Add repository**.
2. Under **Current branch** it should say **main**.

### 3. Make the release signing key (once, ever)
The app installs an update only if it is signed with your key, so nobody else can push a fake update to your players.
1. Open **PowerShell** in MTGsimV2: in File Explorer open the folder, click the address bar, type `powershell`, press Enter.
2. Run:
   ```
   powershell -ExecutionPolicy Bypass -File tools\release\keygen.ps1
   ```
3. It makes two files in **C:\Users\<you>\.proliferate-release\** (outside the project, so they can never be uploaded):
   - `proliferate-release-private.key`: **your PRIVATE key.**
     **Back it up now** (a USB stick, plus your password manager). If you lose it, players' apps cannot update any
     more: they would have to download a new version by hand once.
     **Never** copy it into MTGsimV2 or E:\Proliferate, never upload it, never send it to anyone.
   - `proliferate-release-public.txt`: the public key (safe to share).
4. The script prints a line that starts with `publicKey=`. Open **MTGsimV2\release.properties** in Notepad, replace
   the line `publicKey=` with the printed line, and save.
5. Rebuild the app afterwards (Part 2): only apps built after this step check for updates.

### 4. Publish the source (do this every time you want GitHub to have your latest work)
1. In PowerShell in MTGsimV2, run:
   ```
   powershell -ExecutionPolicy Bypass -File tools\release\sync-to-repo.ps1
   ```
   It mirrors only the publishable files into E:\Proliferate. It takes seconds, prints what changed, and never touches
   `E:\Proliferate\.git`. It leaves out: `dist\`, `backups\`, build output, logs, `results\`, `reports\`, the Forge
   engine (CI downloads it at the commit in `engine\FORGE_COMMIT`), Maven/JDK downloads, keys, and your personal
   folders (`my-decks\` except the example deck, `irulan-tests\`, `research_notes\`, `neoforge-research\`, the old
   `MTGsimV2\` copy inside the folder). Add `-WhatIf` to only see what it would do.
   If it warns about a file over 50 MB, or stops because something looks like a key, do not commit. Find out why first.
2. Switch to **GitHub Desktop**. The left column lists every changed file. Click a few to review them.
3. Bottom left: type a short **Summary** (e.g. `First version of Proliferate` or `Version 0.3.0: new mana UI`).
4. Click **Commit to main**.
5. Click **Push origin** (top bar). The first push uploads everything, about 15 MB.

### 5. Let GitHub sign releases for you (optional, only if you use automatic builds, Part 3 option B)
1. Open `C:\Users\<you>\.proliferate-release\proliferate-release-private.key` in Notepad and copy its one line.
2. On github.com, open the repository, then **Settings → Secrets and variables → Actions → New repository secret**.
3. **Name:** `PROLIFERATE_SIGNING_KEY`. **Secret:** paste the line. Click **Add secret**. (GitHub never shows it
   again, not even to you. That is normal.)
4. If you will use the engine-refresh workflow later: **Settings → Actions → General → Workflow permissions**, tick
   **Allow GitHub Actions to create and approve pull requests**, then click **Save**.

### About a private repository
- **Updates:** GitHub serves release downloads only to people signed in with access, so players' apps cannot see
  them yet. They show "Updates not available yet" and keep quiet. **Updates start working for everyone the moment
  the repository is public.** Until then, test a new version yourself by unzipping it by hand into a new folder.
  (The app deliberately does not support login tokens for private downloads: a token inside the app could be
  copied by anyone.)
- **Automatic builds (GitHub Actions):** private repositories get **2,000 free minutes a month**, and Windows
  machines count **double**. One release build takes roughly 25-45 minutes, so about 60-90 counted minutes. The
  release workflow runs **only when you press Run workflow**; pushing a version tag starts nothing. The weekly engine-refresh
  workflow stays **off** until you switch it on (Part 6). Public repositories have no minute limit.
- **The GPL (the licence of Forge and Proliferate):** while the repository is private and you share the app with
  nobody, you owe nobody the source. If you **give the app to friends before going public**, offer them the source
  too: invite them to the repository (**Settings → Collaborators → Add people**), or include a source zip
  (repository page → **Code → Download ZIP**). Going public covers everyone at once.

---

## Part 2: Build a version (on your PC)
1. Set the version: open **version.txt** (MTGsimV2) and write the number, e.g. `0.2.0`. It is the one place the
   version lives: the app's About page, the packager and the update check all read it.
2. Write what's new in **docs\release-notes\<version>.md** (e.g. `docs\release-notes\0.2.0.md`). Short bullet points
   for players.
3. Build:
   ```
   powershell -ExecutionPolicy Bypass -File tools\package-app.ps1 -Zip
   ```
   This makes `dist\Proliferate-<version>-windows.zip`.
4. Get the Mac app: **Actions → Mac app → Run workflow** on the same commit. When it is green, download its
   `Proliferate-<version>-mac` file and put the `.dmg` inside it in `dist\`.
5. Sign it:
   ```
   powershell -ExecutionPolicy Bypass -File tools\release\make-release.ps1
   ```
   This adds `dist\latest.json` (version, notes, download links, sizes, SHA-256, signatures; Windows and Mac),
   `dist\install.sh` and `dist\release-notes-<version>.md`. Without the `.dmg` it stops and writes nothing, because Mac
   players would be told they are up to date. It also refuses if your private key does not match the publicKey in
   release.properties.

## Part 3: Publish a release
Do Part 1 step 4 first (sync, commit, push), so the source on GitHub matches the release.

**Option A: by hand (recommended while private: uses no Actions minutes)**
1. On github.com open the repository and click **Releases** (right column), then **Draft a new release**.
2. **Choose a tag** → type `v0.2.0` (a `v` plus the version.txt number) → **Create new tag: v0.2.0 on publish**.
3. **Release title:** `Proliferate 0.2.0`. Paste the text of `dist\release-notes-0.2.0.md` into the description.
4. Drag all **four** files from `dist\` into **Attach binaries**: `Proliferate-0.2.0-windows.zip`,
   `Proliferate-0.2.0-mac.dmg`, `latest.json` and `install.sh`. (Without latest.json the apps cannot see the release;
   without install.sh the site's Terminal line for the Mac fails.)
5. Leave **Set as a pre-release** unticked and **Set as the latest release** ticked. Click **Publish release**.

**Option B: automatic (GitHub builds, tests, signs and publishes)** *(untested until its first run)*
1. Needs Part 1 step 5 (the secret), and version.txt must already be pushed with the new number.
2. **Actions → Mac app → Run workflow**. When it is green, copy the number at the end of the run's address.
3. **Actions → Release → Run workflow**, paste that number in **mac_run**, then **Run workflow**. (Pushing a tag starts
   nothing.)
4. If it turns green, the release appears under **Releases** with all four files. If a step turns red, click it to read
   the reason. It stops before building when that version already has a release, and never changes an existing one.

## Part 4: How players get updates
- Players download the zip once from the **Releases** page, unzip it anywhere and start `Proliferate.exe`.
- After that, the app looks once a day. When there is a new version they see "Proliferate 0.3.0 is available":
  **What's new**, **Download**, then **Restart to update**. Their decks (`Documents\Proliferate`), results and
  settings are kept. The previous version stays in `previous-version\`, and a failed update is undone by itself.
- New cards from Forge reach them without a new version: once a day the app offers "N new cards available (from
  Forge)", or installs them by itself if they turned that on in Settings.
- Important: zips built **before** this update system (the `Proliferate-0.2.0-windows.zip` from 10 Dec 2026
  morning, all Stackwise zips) do not update themselves. Rebuild and publish 0.2.0 (or 0.2.1) with Part 2, and
  give that one to players.

## Part 5: Publishing a later version
1. Work and test in MTGsimV2 as usual.
2. Raise **version.txt** (0.2.0 → 0.3.0). Write **docs\release-notes\0.3.0.md**.
3. Part 1 step 4 (sync → review in GitHub Desktop → **Commit to main** → **Push origin**).
4. Part 2 steps 3-5 (build, Mac app, sign) and Part 3 option A, or Part 3 option B.

## Part 6: Newer Forge engine (new mechanics)
`engine\FORGE_COMMIT` pins the exact Forge version every build uses. The **Engine refresh** workflow moves it to
Forge's newest version, builds, tests and opens a pull request for you to merge. *(Untested until its first run.)*
- Run it by hand: **Actions → Engine refresh → Run workflow**.
- Weekly on its own (best after going public, because of the minutes): **Settings → Secrets and variables →
  Actions → Variables → New repository variable**, name `ENGINE_REFRESH_ENABLED`, value `true`.
- After merging its pull request: in GitHub Desktop, click **Fetch origin** and then **Pull**. Then copy the new
  `engine\FORGE_COMMIT` (and `bridge\Launcher.java`) back into MTGsimV2, and run `setup.bat` to get the new engine
  locally. Play a game with it before you release.

## Part 7: Donation links
- **On the GitHub page:** edit `.github\FUNDING.yml` in MTGsimV2. Remove the `#` in front of `ko_fi:` and/or
  `github:` and put in your names. Then sync, commit and push. GitHub then shows a **Sponsor** button.
  (GitHub Sponsors needs its own sign-up at github.com/sponsors.)
- **In the app:** open `#/settings?owner=1` in the app, then set the Ko-fi / Sponsors links (docs\DONATIONS.md).

## Part 8: Making the repository public (checklist)
Before you flip it, check:
1. **Personal decks:** only `my-decks\example-mutant-menace.txt` is published. To publish more decks, add a
   `!my-decks/<file>` line in `.gitignore` and the file name in `$publicDecks` in `tools\release\sync-to-repo.ps1`.
2. **No keys or tokens anywhere, including old commits:** on github.com, search the repository for
   `PRIVATE KEY`, `MC4CAQAw`, `token`, `password`. In GitHub Desktop, look through **History**. If a secret was
   ever committed, deleting it later does not remove it from history. Ask for help before going public, and replace
   that key.
3. **README, LICENSE and the disclaimer** are there: `README.md` (with the "Unofficial fan content…" paragraph),
   `LICENSE` (GPL-3.0).
4. Things you may prefer to keep private: the internal notes in `docs\` (QA rounds, NAME-IDEAS, OVERNIGHT-SUMMARY,
   TESTER-REVIEW). Delete them in E:\Proliferate or exclude them in `sync-to-repo.ps1` (and `.gitignore`).
4b. *(R14 release audit, docs/QA-R14/release.md)* Also decide on: `progress.md` (internal log that names you), the
   "Copyright (C) 2026 <name>" line in every source header, and whether `docs\edhrec-pitch\*.png` (used as README
   screenshots) are fine to show. Turn on **Settings > Code security > Private vulnerability reporting** (SECURITY.md
   points people there), and make the first release from a build whose zip you have unpacked and started once.
5. Flip it: **Settings → General → Danger Zone → Change visibility → Change to public**, then confirm.
6. From now on players' apps see your releases, with no app change needed. Optionally switch on the weekly engine
   refresh (Part 6).

## Never upload
- `proliferate-release-private.key` (or its contents anywhere except the GitHub secret).
- Any password, token or API key. `data\keys.json` and `*.key` / `*.pem` are excluded, but stay careful.
- `dist\` zips into the source (they belong under **Releases**, not in the code).
- Personal decks you want private (see Part 8, item 1).

## If something goes wrong
- **"Updates not set up yet"** in the app: `publicKey=` in release.properties is empty, or the app was built before
  you filled it in. Fill it in and rebuild.
- **"Updates not available yet"**: the repository is private, has no release yet, or the release lacks `latest.json`.
- **make-release refuses: "private key does not match"**: you are using another key than the one whose public half is
  in release.properties. Use the backed-up original.
- **Lost the private key**: make a new one (`keygen.ps1 -Force`), paste the new publicKey, publish a new version, and
  tell players to download it by hand once. Their old apps only trust the old key.
