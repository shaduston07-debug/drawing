import SwiftUI
import Photos

/// The photos and videos on this phone, shown live from the Photos library.
struct PhoneLibraryView: View {
    @Environment(PhoneLibrary.self) private var library
    @Environment(GalleryStore.self) private var store
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.displayScale) private var displayScale

    @State private var selecting = false
    @State private var selection: [String: PHAsset] = [:]
    @State private var viewing: ViewerStart?
    @State private var message: String?

    struct ViewerStart: Identifiable { let id: Int }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("Phone")
                .toolbar { toolbarItems }
                .overlay(alignment: .bottom) {
                    if let progress = store.importProgress { ImportBanner(progress: progress) }
                }
                .fullScreenCover(item: $viewing) { start in
                    PhoneViewer(startIndex: start.id)
                }
                .alert(message ?? "", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
                    Button("OK", role: .cancel) {}
                }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { library.refreshStatus() }
        }
    }

    @ViewBuilder
    private var content: some View {
        switch library.status {
        case .notDetermined:
            ContentUnavailableView {
                Label("See Your Phone's Photos", systemImage: "photo.on.rectangle.angled")
            } description: {
                Text("Allow access to browse every photo and video on this phone from inside Vault Gallery, behind your passcode.")
            } actions: {
                Button("Allow Access") { Task { await library.requestAccess() } }
                    .buttonStyle(.borderedProminent)
            }
        case .authorized, .limited:
            grid
        default:
            ContentUnavailableView {
                Label("No Access to Photos", systemImage: "lock.slash")
            } description: {
                Text("Turn on photo access for Vault Gallery in Settings to see your phone's photos here.")
            } actions: {
                openSettingsButton
            }
        }
    }

    private var openSettingsButton: some View {
        Button("Open Settings") {
            if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
        }
        .buttonStyle(.borderedProminent)
    }

    private var grid: some View {
        @Bindable var library = library
        return ScrollView {
            if library.status == .limited {
                HStack {
                    Text("You've allowed only some photos.")
                        .font(.footnote)
                    Spacer()
                    Button("Change") {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                    .font(.footnote)
                }
                .padding(.horizontal)
            }
            Picker("Show", selection: $library.filter) {
                ForEach(PhoneLibrary.Filter.allCases) { Text($0.rawValue).tag($0) }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal)
            .padding(.bottom, 6)

            if library.count == 0 {
                Text("Nothing here yet.")
                    .foregroundStyle(.secondary)
                    .padding(.top, 60)
            }
            LazyVGrid(columns: gridColumns, spacing: 2) {
                ForEach(0..<library.count, id: \.self) { index in
                    if let asset = library.asset(at: index) {
                        cell(asset, index: index)
                    }
                }
            }
            Text("\(library.count) items")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .padding()
        }
    }

    private func cell(_ asset: PHAsset, index: Int) -> some View {
        let side = 140 * displayScale
        return Button {
            if selecting {
                let id = asset.localIdentifier
                if selection[id] == nil { selection[id] = asset } else { selection[id] = nil }
            } else {
                viewing = ViewerStart(id: index)
            }
        } label: {
            SquareThumbnail(
                loadID: asset.localIdentifier,
                load: { await AssetLoader.image(for: asset, size: CGSize(width: side, height: side)) },
                duration: asset.mediaType == .video ? asset.duration : nil,
                isFavorite: asset.isFavorite,
                selected: selecting ? selection[asset.localIdentifier] != nil : nil
            )
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button { Task { await copyToVault([asset], move: false) } } label: {
                Label("Copy to Vault", systemImage: "lock.doc")
            }
            Button { Task { await copyToVault([asset], move: true) } } label: {
                Label("Move to Vault", systemImage: "lock.rectangle.stack")
            }
            Button { Task { await library.setFavorite([asset], to: !asset.isFavorite) } } label: {
                Label(asset.isFavorite ? "Unfavorite" : "Favorite", systemImage: asset.isFavorite ? "heart.slash" : "heart")
            }
            Button(role: .destructive) { Task { await library.delete([asset]) } } label: {
                Label("Delete from Phone", systemImage: "trash")
            }
        }
    }

    @ToolbarContentBuilder
    private var toolbarItems: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) { LockNowButton() }
        if library.canRead && library.count > 0 {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if selecting {
                    let allSelected = selection.count == library.count
                    Button(allSelected ? "Deselect All" : "Select All") {
                        selection = allSelected ? [:] : library.allAssetsByID()
                    }
                }
                Button(selecting ? "Done" : "Select") {
                    selecting.toggle()
                    selection = [:]
                }
            }
        }
        if selecting {
            ToolbarItemGroup(placement: .bottomBar) {
                let picked = Array(selection.values)
                Menu {
                    Button { Task { await copyToVault(picked, move: false) } } label: {
                        Label("Copy to Vault", systemImage: "lock.doc")
                    }
                    Button { Task { await copyToVault(picked, move: true) } } label: {
                        Label("Move to Vault (removes from Photos)", systemImage: "lock.rectangle.stack")
                    }
                } label: {
                    Label("Vault", systemImage: "lock.rectangle.stack")
                }
                .disabled(picked.isEmpty)
                Spacer()
                Text(picked.isEmpty ? "Select Items" : "\(picked.count) Selected")
                    .font(.subheadline)
                Spacer()
                Button(role: .destructive) {
                    Task {
                        if await library.delete(picked) { selection = [:] }
                    }
                } label: {
                    Image(systemName: "trash")
                }
                .disabled(picked.isEmpty)
            }
        }
    }

    private func copyToVault(_ assets: [PHAsset], move: Bool) async {
        let copied = await store.importAssets(assets)
        selection = [:]
        selecting = false
        if move, !copied.isEmpty {
            await library.delete(copied)
        }
        if !copied.isEmpty, store.lastError == nil {
            message = move ? "Moved \(copied.count) to the vault." : "Copied \(copied.count) to the vault."
        } else if let error = store.lastError {
            message = error
            store.lastError = nil
        }
    }
}

/// Swipe through the phone's photos full screen.
struct PhoneViewer: View {
    @Environment(PhoneLibrary.self) private var library
    @Environment(GalleryStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.displayScale) private var displayScale

    @State private var index: Int
    @State private var chromeHidden = false
    @State private var message: String?

    init(startIndex: Int) {
        _index = State(initialValue: startIndex)
    }

    private var current: PHAsset? { library.asset(at: index) }

    var body: some View {
        NavigationStack {
            TabView(selection: $index) {
                ForEach(0..<library.count, id: \.self) { i in
                    if let asset = library.asset(at: i) {
                        page(asset, index: i).tag(i)
                    }
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .background(Color.black)
            .ignoresSafeArea()
            .navigationBarTitleDisplayMode(.inline)
            .navigationTitle(current?.creationDate?.formatted(date: .abbreviated, time: .shortened) ?? "")
            .toolbarBackground(.visible, for: .navigationBar, .bottomBar)
            .toolbar(chromeHidden ? .hidden : .visible, for: .navigationBar, .bottomBar)
            .statusBarHidden(chromeHidden)
            .toolbar { toolbarItems }
            .onChange(of: library.count) { _, count in
                if count == 0 { dismiss() } else if index >= count { index = count - 1 }
            }
            .alert(message ?? "", isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
                Button("OK", role: .cancel) {}
            }
        }
    }

    @ViewBuilder
    private func page(_ asset: PHAsset, index i: Int) -> some View {
        if asset.mediaType == .video {
            VideoPage(loadID: asset.localIdentifier, isActive: i == index) {
                await AssetLoader.playerItem(for: asset)
            }
        } else {
            let screen = UIScreen.main.bounds.size
            PhotoPage(loadID: asset.localIdentifier, load: {
                await AssetLoader.image(for: asset,
                                        size: CGSize(width: screen.width * displayScale * 2, height: screen.height * displayScale * 2),
                                        contentMode: .aspectFit, fast: false)
            }, onTap: { withAnimation { chromeHidden.toggle() } })
        }
    }

    @ToolbarContentBuilder
    private var toolbarItems: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("Done") { dismiss() }
        }
        ToolbarItemGroup(placement: .bottomBar) {
            if let asset = current {
                Menu {
                    Button { Task { await toVault(asset, move: false) } } label: {
                        Label("Copy to Vault", systemImage: "lock.doc")
                    }
                    Button { Task { await toVault(asset, move: true) } } label: {
                        Label("Move to Vault (removes from Photos)", systemImage: "lock.rectangle.stack")
                    }
                } label: {
                    Image(systemName: "lock.rectangle.stack")
                }
                Spacer()
                Button {
                    Task { await library.setFavorite([asset], to: !asset.isFavorite) }
                } label: {
                    Image(systemName: asset.isFavorite ? "heart.fill" : "heart")
                }
                Spacer()
                Button(role: .destructive) {
                    Task { await library.delete([asset]) }
                } label: {
                    Image(systemName: "trash")
                }
            }
        }
    }

    private func toVault(_ asset: PHAsset, move: Bool) async {
        let copied = await store.importAssets([asset])
        if copied.isEmpty {
            message = store.lastError ?? "Couldn't copy this item."
            store.lastError = nil
        } else if move {
            await library.delete(copied)
        } else {
            message = "Copied to the vault."
        }
    }
}
