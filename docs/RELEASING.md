# Releases and signing

Android only lets an app be updated by an APK signed with the same key as the one installed.
That makes the signing key the thing to protect: whoever holds it can ship an update to every TV
running an official build. Quiet Frame keeps it in one place, behind two approvals.

## How a change reaches people's TVs

1. **Pull request.** `main` is protected. Changes arrive as pull requests and need the
   maintainer's approving review (`.github/CODEOWNERS`) before they can be merged.
2. **Tag.** The maintainer tags a commit on `main`, for example `v2.0.1`.
3. **Approval.** The tag starts the `release` job in `.github/workflows/build.yml`. It runs in the
   `release` environment, which GitHub holds until the maintainer approves that specific run.
   The job refuses tags that don't point at a commit on `main`.
4. **Sign and publish.** Only then does GitHub hand the job the signing key. It builds
   `QuietFrame.apk`, signs it, deletes the key from the build machine and attaches the APK to a
   GitHub Release.

The key is stored as an encrypted secret of the `release` environment. It is not in the
repository, pull requests from forks never see it, and no workflow outside that environment can
read it.

Everything else is unofficial by construction: the APK that every push and pull request builds
for testing is signed with a key made for that one run, and a build on your own computer is
signed with your computer's debug key. Neither can install over an official release, or over
someone else's build.

## One-time setup (maintainer)

Needs a JDK (for `keytool`) and the GitHub CLI signed in as the repository owner.

```powershell
tools\new-release-key.ps1
```

The script asks for a password, creates the keystore outside the repository
(`~/quietframe-release.keystore` unless you pass `-Keystore`), and stores the keystore and
password as secrets of the `release` environment. **Back up the keystore file and remember the
password.** GitHub will not show either again, and if both are lost the next release can only be
installed after uninstalling the old one.

## Cutting a release

```powershell
git switch main; git pull
# bump versionCode and versionName in app/build.gradle.kts through a pull request first
git tag v2.0.1
git push origin v2.0.1
```

Then open the run under **Actions**, choose **Review deployments**, and approve `release`.
