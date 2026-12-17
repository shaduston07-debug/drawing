# Vault Gallery

A photo gallery for iPhone, iPad and Android that only opens with **your own passcode**.

- **Your passcode, nobody else's.** You choose a 4- or 6-digit code the first time you open the app. Only a salted PBKDF2 hash of it is stored (in the iOS Keychain, or the Android app's private storage), never the code itself. After 5 wrong tries the keypad pauses for 30 seconds, then for twice as long after each further wrong try (up to an hour).
- **Phone tab: your real photos.** Browse every photo and video on the phone directly, live from the system library: filter by Favorites or Videos, swipe through them full screen, pinch to zoom, play videos, favourite, share or delete them.
- **Vault tab: private photos.** Copy or move photos into the vault. Vault items live only inside the app: they don't show in Photos/Gallery, the Files app or file managers. On Android they are also kept out of backups and device transfers.
- **Drag to select (Android).** Long-press a photo and, without lifting your finger, slide across and down the grid: everything from the first photo to the one under your finger is selected. Hold near the top or bottom edge to scroll while selecting. Starting on a photo that's already selected deselects instead.
- **Zip selected photos (Android).** In either tab, tap **Select**, pick photos and videos (or tap **Select all**), then tap the zip button. The zip is saved straight to your phone's **Downloads** folder and stays there, so you can share or email it again later without redoing it. Files keep their original names (vault items are named by date). Before the zip is made you choose its size: photos **High** (3072 px), **Medium** (2048 px) or **Small** (1280 px), and videos **Keep as they are**, **Make smaller (720p)** or **Leave out**; the dialog shows roughly how big the zip will be. Shrunk photos keep their date, location and camera details; GIFs and small photos go in as they are, and a video that can't be re-encoded goes in unchanged. Most email services can't take attachments over 25 MB: share bigger zips to a cloud app such as Google Drive instead.
- **Import zips (Android).** In the Vault tab, tap **+ → From zip file**, or open or share a .zip from Files or an email and choose **Vault Gallery**. The photos and videos inside are read straight from the zip into the vault, keeping their names; other files are left out. A zip opened from another app waits until you enter your passcode.
- **Locks itself.** The app locks when you leave it, immediately or after 1 or 5 minutes (set this in Settings). Its contents are hidden in the app switcher, and on Android also from screenshots.
- **Forgot the code?** It can't be recovered or bypassed. The only way back in is to erase the vault and start over. Photos on your phone are never touched by that.

## Download

Every push is built by GitHub Actions. The newest builds are on the **latest** release of this repository:

- **VaultGallery.apk** (Android 11 or later): open it on your phone and allow installing from your browser or file manager when asked.
- **VaultGallery.ipa** (iOS/iPadOS 17 or later): unsigned. Sign and install it with **SideStore**, **AltStore** or **Sideloadly** using your Apple ID. With a free Apple ID the app has to be refreshed every 7 days.

The first time you open the Phone tab, the app asks for access to your photos. Choose **Allow full access** (iOS) or **Allow all** (Android) to see everything.

## Building it yourself

- **iOS, no Mac:** open `ios/VaultGallery.swiftpm` in **Swift Playgrounds** on an iPad and tap ▶︎ Run.
- **iOS with a Mac:** open `ios/VaultGallery.swiftpm` in Xcode, set your signing team and run on your device. CI instead generates an Xcode project from `ios/project.yml` with XcodeGen.
- **Android:** `cd android && ./gradlew assembleRelease`. The APK is `android/app/build/outputs/apk/release/app-release.apk`. Builds are signed with `android/sideload.keystore`, a fixed key kept in this repository, so each new build installs over the last one and keeps your vault. That key is public, so it proves nothing about who built an APK. Use it for personal sideloading only.

## Project layout

```
ios/
  VaultGallery.swiftpm/Sources/
    VaultGalleryApp.swift   App entry; shows setup, lock screen or the app
    PasscodeVault.swift     PBKDF2 hash in the Keychain
    LockManager.swift       Lock state, wrong-attempt pauses, auto-lock
    PasscodeViews.swift     Keypad, create/change passcode, lock screen
    PhoneLibrary.swift      Live access to the Photos library (PhotoKit)
    PhoneLibraryView.swift  Phone tab and its full-screen viewer
    GalleryStore.swift      Private vault storage (Data Protection: complete)
    VaultView.swift         Vault tab and its full-screen viewer
    SettingsView.swift      Settings tab
  project.yml               XcodeGen spec used by CI
android/app/src/main/java/com/mangashaduston/vaultgallery/
    Passcode.kt             PBKDF2 hash in private storage
    AppViewModel.kt         Lock state, wrong-attempt pauses, auto-lock
    LockScreens.kt          Keypad, create/change passcode, lock screen
    PhoneLibrary.kt         Live access to the phone's photos (MediaStore)
    VaultStore.kt           Private vault storage
    GridScreens.kt          Phone and Vault tabs
    Viewer.kt               Full-screen viewer
    SettingsScreen.kt       Settings tab
```
