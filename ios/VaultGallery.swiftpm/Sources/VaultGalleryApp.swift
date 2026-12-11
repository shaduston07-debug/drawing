import SwiftUI

@main
struct VaultGalleryApp: App {
    @State private var lock = LockManager()
    @State private var gallery = GalleryStore()
    @State private var phone = PhoneLibrary()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(lock)
                .environment(gallery)
                .environment(phone)
        }
    }
}

/// Shows exactly one of: passcode setup, the lock screen, or the gallery.
/// The gallery is never built while the app is locked.
struct RootView: View {
    @Environment(LockManager.self) private var lock
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ZStack {
            switch lock.phase {
            case .setup:
                PasscodeSetupView(mode: .create)
            case .locked:
                LockScreenView()
            case .unlocked:
                MainView()
            }

            // Hide the photos in the app switcher and Control Center.
            if scenePhase != .active && lock.phase == .unlocked {
                PrivacyCover()
            }
        }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .background: lock.didEnterBackground()
            case .active: lock.didBecomeActive()
            default: break
            }
        }
    }
}

struct PrivacyCover: View {
    var body: some View {
        ZStack {
            VaultBackground()
            Image(systemName: "lock.fill")
                .font(.system(size: 54))
                .foregroundStyle(.white)
        }
        .transition(.opacity)
    }
}

struct VaultBackground: View {
    var body: some View {
        LinearGradient(
            colors: [Color(red: 0.16, green: 0.12, blue: 0.43), Color(red: 0.38, green: 0.19, blue: 0.66)],
            startPoint: .top, endPoint: .bottom
        )
        .ignoresSafeArea()
    }
}
