import SwiftUI
import Photos

struct SettingsView: View {
    @Environment(LockManager.self) private var lock
    @Environment(GalleryStore.self) private var store
    @Environment(PhoneLibrary.self) private var library

    @State private var changingPasscode = false
    @State private var confirmErase = false

    var body: some View {
        @Bindable var lock = lock
        NavigationStack {
            Form {
                Section {
                    Button("Change Passcode") { changingPasscode = true }
                    Picker("Auto-Lock", selection: $lock.autoLockDelay) {
                        Text("Immediately").tag(0)
                        Text("After 1 minute").tag(60)
                        Text("After 5 minutes").tag(300)
                    }
                    Button("Lock Now") { lock.lock() }
                } header: {
                    Text("Passcode")
                } footer: {
                    Text("Your \(lock.codeLength)-digit code is the only way into this app. After 5 wrong tries the keypad pauses, for longer each time. The app is hidden in the app switcher.")
                }

                Section("Phone Photos") {
                    LabeledContent("Access", value: accessText)
                    Button("Change in Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                }

                Section {
                    LabeledContent("Items", value: "\(store.items.count)")
                    LabeledContent("Storage", value: ByteCountFormatter.string(fromByteCount: store.totalBytes, countStyle: .file))
                    Button("Erase Vault", role: .destructive) { confirmErase = true }
                        .disabled(store.items.isEmpty)
                } header: {
                    Text("Vault")
                } footer: {
                    Text("Vault items live only inside this app and are encrypted by iOS while your phone is locked. Deleting the app deletes them.")
                }
            }
            .navigationTitle("Settings")
            .toolbar { ToolbarItem(placement: .topBarLeading) { LockNowButton() } }
            .fullScreenCover(isPresented: $changingPasscode) {
                PasscodeSetupView(mode: .change) { changingPasscode = false }
            }
            .confirmationDialog("Erase every item in the vault?", isPresented: $confirmErase, titleVisibility: .visible) {
                Button("Erase Vault", role: .destructive) { store.eraseAll() }
            } message: {
                Text("Photos on your phone aren't affected. This can't be undone.")
            }
        }
    }

    private var accessText: String {
        switch library.status {
        case .authorized: return "All Photos"
        case .limited: return "Selected Photos"
        case .notDetermined: return "Not Asked Yet"
        default: return "Off"
        }
    }
}
