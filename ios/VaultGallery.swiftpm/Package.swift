// swift-tools-version: 5.9

// Vault Gallery: a private photo and video gallery that only opens with your own passcode.
// Open this folder (VaultGallery.swiftpm) in Swift Playgrounds on iPad, or in Xcode on a Mac.

import PackageDescription
import AppleProductTypes

let package = Package(
    name: "VaultGallery",
    platforms: [
        .iOS("17.0")
    ],
    products: [
        .iOSApplication(
            name: "Vault Gallery",
            targets: ["AppModule"],
            bundleIdentifier: "com.mangashaduston.vaultgallery",
            displayVersion: "1.0",
            bundleVersion: "1",
            appIcon: .placeholder(icon: .camera),
            accentColor: .presetColor(.purple),
            supportedDeviceFamilies: [
                .pad,
                .phone
            ],
            supportedInterfaceOrientations: [
                .portrait,
                .landscapeRight,
                .landscapeLeft,
                .portraitUpsideDown(.when(deviceFamilies: [.pad]))
            ],
            capabilities: [
                .photoLibrary(purposeString: "Lets Vault Gallery show the photos and videos on your phone, behind your passcode."),
                .photoLibraryAdd(purposeString: "Lets you save photos from your vault back to your photo library when you choose to.")
            ]
        )
    ],
    targets: [
        .executableTarget(
            name: "AppModule",
            path: "Sources"
        )
    ]
)
