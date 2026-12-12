import SwiftUI
import PhotosUI
import AVFoundation

enum VaultFilter: String, CaseIterable, Identifiable {
    case all = "All", favorites = "Favorites", videos = "Videos"
    var id: Self { self }

    func matches(_ item: MediaItem) -> Bool {
        switch self {
        case .all: return true
        case .favorites: return item.isFavorite
        case .videos: return item.kind == .video
        }
    }
}

/// Photos and videos kept privately inside the app.
struct VaultView: View {
    @Environment(GalleryStore.self) private var store

    @State private var filter: VaultFilter = .all
    @State private var pickerItems: [PhotosPickerItem] = []
    @State private var showPicker = false
    @State private var showFiles = false
    @State private var selecting = false
    @State private var selection: Set<UUID> = []
    @State private var viewing: MediaItem?
    @State private var confirmDelete = false

    private var visible: [MediaItem] { store.items.filter(filter.matches) }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("Vault")
                .toolbar { toolbarItems }
                .overlay(alignment: .bottom) {
                    if let progress = store.importProgress { ImportBanner(progress: progress) }
                }
                .photosPicker(isPresented: $showPicker, selection: $pickerItems, maxSelectionCount: nil,
                              selectionBehavior: .ordered, matching: .any(of: [.images, .videos]))
                .onChange(of: pickerItems) { _, picks in
                    guard !picks.isEmpty else { return }
                    pickerItems = []
                    Task { await store.importFromPhotos(picks) }
                }
                .fileImporter(isPresented: $showFiles, allowedContentTypes: [.image, .movie],
                              allowsMultipleSelection: true) { result in
                    if case .success(let urls) = result {
                        Task { await store.importFromFiles(urls) }
                    }
                }
                .fullScreenCover(item: $viewing) { item in
                    VaultViewer(ids: visible.map(\.id), startID: item.id)
                }
                .confirmationDialog("Delete \(selection.count) items from the vault?", isPresented: $confirmDelete,
                                    titleVisibility: .visible) {
                    Button("Delete", role: .destructive) {
                        store.delete(selection)
                        selection = []
                        selecting = false
                    }
                } message: {
                    Text("They'll be permanently removed. This can't be undone.")
                }
                .alert(store.lastError ?? "", isPresented: Binding(get: { store.lastError != nil },
                                                                   set: { if !$0 { store.lastError = nil } })) {
                    Button("OK", role: .cancel) {}
                }
        }
    }

    @ViewBuilder
    private var content: some View {
        if store.items.isEmpty {
            ContentUnavailableView {
                Label("Your Vault Is Empty", systemImage: "lock.rectangle.stack")
            } description: {
                Text("Photos and videos you add here are kept only inside this app, behind your passcode. Use the Phone tab to move photos in, or tap +.")
            } actions: {
                Button("Add Photos") { showPicker = true }
                    .buttonStyle(.borderedProminent)
            }
        } else {
            ScrollView {
                Picker("Show", selection: $filter) {
                    ForEach(VaultFilter.allCases) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal)
                .padding(.bottom, 6)

                LazyVGrid(columns: gridColumns, spacing: 2) {
                    ForEach(visible) { item in cell(item) }
                }
                Text("\(visible.count) items")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding()
            }
        }
    }

    private func cell(_ item: MediaItem) -> some View {
        Button {
            if selecting {
                if selection.contains(item.id) { selection.remove(item.id) } else { selection.insert(item.id) }
            } else {
                viewing = item
            }
        } label: {
            SquareThumbnail(
                loadID: item.id.uuidString,
                load: { await ImageLoader.thumbnail(for: item, in: store) },
                duration: item.duration,
                isFavorite: item.isFavorite,
                selected: selecting ? selection.contains(item.id) : nil
            )
        }
        .buttonStyle(.plain)
        .contextMenu {
            ShareLink(item: store.url(for: item))
            Button { store.toggleFavorite(item.id) } label: {
                Label(item.isFavorite ? "Unfavorite" : "Favorite", systemImage: item.isFavorite ? "heart.slash" : "heart")
            }
            Button(role: .destructive) { store.delete([item.id]) } label: {
                Label("Delete", systemImage: "trash")
            }
        }
    }

    @ToolbarContentBuilder
    private var toolbarItems: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) { LockNowButton() }
        ToolbarItemGroup(placement: .topBarTrailing) {
            if selecting && !visible.isEmpty {
                let allSelected = visible.allSatisfy { selection.contains($0.id) }
                Button(allSelected ? "Deselect All" : "Select All") {
                    selection = allSelected ? [] : Set(visible.map(\.id))
                }
            }
            if !store.items.isEmpty {
                Button(selecting ? "Done" : "Select") {
                    selecting.toggle()
                    selection = []
                }
            }
            Menu {
                Button { showPicker = true } label: { Label("From Photos", systemImage: "photo.on.rectangle") }
                Button { showFiles = true } label: { Label("From Files", systemImage: "folder") }
            } label: {
                Image(systemName: "plus")
            }
            .accessibilityLabel("Add")
        }
        if selecting {
            ToolbarItemGroup(placement: .bottomBar) {
                let urls = store.items.filter { selection.contains($0.id) }.map { store.url(for: $0) }
                ShareLink(items: urls) { Image(systemName: "square.and.arrow.up") }
                    .disabled(urls.isEmpty)
                Spacer()
                Button {
                    let allFavorite = store.items.filter { selection.contains($0.id) }.allSatisfy(\.isFavorite)
                    store.setFavorite(selection, to: !allFavorite)
                } label: {
                    Image(systemName: "heart")
                }
                .disabled(selection.isEmpty)
                Spacer()
                Button(role: .destructive) { confirmDelete = true } label: { Image(systemName: "trash") }
                    .disabled(selection.isEmpty)
            }
        }
    }
}

/// Swipe through vault items full screen.
struct VaultViewer: View {
    @Environment(GalleryStore.self) private var store
    @Environment(\.dismiss) private var dismiss

    @State private var ids: [UUID]
    @State private var currentID: UUID
    @State private var chromeHidden = false
    @State private var confirmDelete = false

    init(ids: [UUID], startID: UUID) {
        _ids = State(initialValue: ids)
        _currentID = State(initialValue: startID)
    }

    private var items: [MediaItem] {
        let byID = Dictionary(uniqueKeysWithValues: store.items.map { ($0.id, $0) })
        return ids.compactMap { byID[$0] }
    }

    private var current: MediaItem? { store.items.first { $0.id == currentID } }

    var body: some View {
        NavigationStack {
            TabView(selection: $currentID) {
                ForEach(items) { item in
                    page(item).tag(item.id)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .background(Color.black)
            .ignoresSafeArea()
            .navigationBarTitleDisplayMode(.inline)
            .navigationTitle(current?.addedAt.formatted(date: .abbreviated, time: .shortened) ?? "")
            .toolbarBackground(.visible, for: .navigationBar, .bottomBar)
            .toolbar(chromeHidden ? .hidden : .visible, for: .navigationBar, .bottomBar)
            .statusBarHidden(chromeHidden)
            .toolbar { toolbarItems }
            .confirmationDialog("Delete from the vault?", isPresented: $confirmDelete, titleVisibility: .visible) {
                Button("Delete", role: .destructive) { deleteCurrent() }
            } message: {
                Text("This can't be undone.")
            }
        }
    }

    @ViewBuilder
    private func page(_ item: MediaItem) -> some View {
        let url = store.url(for: item)
        switch item.kind {
        case .photo:
            PhotoPage(loadID: item.id.uuidString, load: { await ImageLoader.fullImage(at: url) },
                      onTap: { withAnimation { chromeHidden.toggle() } })
        case .video:
            VideoPage(loadID: item.id.uuidString, isActive: item.id == currentID) {
                AVPlayerItem(url: url)
            }
        }
    }

    @ToolbarContentBuilder
    private var toolbarItems: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("Done") { dismiss() }
        }
        ToolbarItemGroup(placement: .bottomBar) {
            if let item = current {
                ShareLink(item: store.url(for: item)) { Image(systemName: "square.and.arrow.up") }
                Spacer()
                Button { store.toggleFavorite(item.id) } label: {
                    Image(systemName: item.isFavorite ? "heart.fill" : "heart")
                }
                Spacer()
                Button(role: .destructive) { confirmDelete = true } label: { Image(systemName: "trash") }
            }
        }
    }

    private func deleteCurrent() {
        guard let index = ids.firstIndex(of: currentID) else { return }
        store.delete([currentID])
        ids.remove(at: index)
        if ids.isEmpty {
            dismiss()
        } else {
            currentID = ids[min(index, ids.count - 1)]
        }
    }
}
