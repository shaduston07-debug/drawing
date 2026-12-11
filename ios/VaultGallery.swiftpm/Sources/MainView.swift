import SwiftUI

struct MainView: View {
    @State private var tab = Tab.phone

    enum Tab { case phone, vault, settings }

    var body: some View {
        TabView(selection: $tab) {
            PhoneLibraryView()
                .tabItem { Label("Phone", systemImage: "photo.on.rectangle") }
                .tag(Tab.phone)
            VaultView()
                .tabItem { Label("Vault", systemImage: "lock.rectangle.stack") }
                .tag(Tab.vault)
            SettingsView()
                .tabItem { Label("Settings", systemImage: "gearshape") }
                .tag(Tab.settings)
        }
    }
}

struct LockNowButton: View {
    @Environment(LockManager.self) private var lock
    var body: some View {
        Button { lock.lock() } label: {
            Image(systemName: "lock.fill")
        }
        .accessibilityLabel("Lock Now")
    }
}
