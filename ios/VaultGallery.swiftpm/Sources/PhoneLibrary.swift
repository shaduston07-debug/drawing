import Foundation
import Observation
import Photos
import UIKit
import AVFoundation
import UniformTypeIdentifiers

/// Direct, live access to the photos and videos on this phone (the system Photos library).
@MainActor
@Observable
final class PhoneLibrary {
    enum Filter: String, CaseIterable, Identifiable {
        case all = "All", favorites = "Favorites", videos = "Videos"
        var id: Self { self }
    }

    private(set) var status: PHAuthorizationStatus
    private(set) var assets: PHFetchResult<PHAsset>?
    var filter: Filter = .all {
        didSet { refetch() }
    }

    @ObservationIgnored private var observer: LibraryObserver?

    init() {
        status = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        if canRead { start() }
    }

    var canRead: Bool { status == .authorized || status == .limited }
    var count: Int { assets?.count ?? 0 }

    func asset(at index: Int) -> PHAsset? {
        guard let assets, index >= 0, index < assets.count else { return nil }
        return assets.object(at: index)
    }

    func index(of asset: PHAsset) -> Int? {
        guard let assets else { return nil }
        let i = assets.index(of: asset)
        return i == NSNotFound ? nil : i
    }

    /// Every asset under the current filter, keyed by local identifier.
    func allAssetsByID() -> [String: PHAsset] {
        var all: [String: PHAsset] = [:]
        assets?.enumerateObjects { asset, _, _ in all[asset.localIdentifier] = asset }
        return all
    }

    func requestAccess() async {
        status = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        if canRead { start() }
    }

    /// Picks up changes made in the Settings app.
    func refreshStatus() {
        let current = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        if current != status {
            status = current
            if canRead { start() }
        } else if canRead {
            refetch()
        }
    }

    private func start() {
        if observer == nil {
            let observer = LibraryObserver { [weak self] change in
                Task { @MainActor in self?.apply(change) }
            }
            PHPhotoLibrary.shared().register(observer)
            self.observer = observer
        }
        refetch()
    }

    private func refetch() {
        guard canRead else { return }
        let options = PHFetchOptions()
        options.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        let image = PHAssetMediaType.image.rawValue
        let video = PHAssetMediaType.video.rawValue
        switch filter {
        case .all:
            options.predicate = NSPredicate(format: "mediaType == %d || mediaType == %d", image, video)
        case .favorites:
            options.predicate = NSPredicate(format: "favorite == YES")
        case .videos:
            options.predicate = NSPredicate(format: "mediaType == %d", video)
        }
        assets = PHAsset.fetchAssets(with: options)
    }

    private func apply(_ change: PHChange) {
        guard let assets, let details = change.changeDetails(for: assets) else { return }
        self.assets = details.fetchResultAfterChanges
    }

    // MARK: Changes (iOS asks you to confirm deletions)

    func setFavorite(_ assets: [PHAsset], to value: Bool) async {
        try? await PHPhotoLibrary.shared().performChanges {
            for asset in assets {
                PHAssetChangeRequest(for: asset).isFavorite = value
            }
        }
    }

    @discardableResult
    func delete(_ assets: [PHAsset]) async -> Bool {
        guard !assets.isEmpty else { return false }
        do {
            try await PHPhotoLibrary.shared().performChanges {
                PHAssetChangeRequest.deleteAssets(assets as NSArray)
            }
            return true
        } catch {
            return false
        }
    }
}

final class LibraryObserver: NSObject, PHPhotoLibraryChangeObserver {
    private let handler: (PHChange) -> Void
    init(handler: @escaping (PHChange) -> Void) { self.handler = handler }
    func photoLibraryDidChange(_ changeInstance: PHChange) { handler(changeInstance) }
}

enum AssetLoader {
    static func image(for asset: PHAsset, size: CGSize, contentMode: PHImageContentMode = .aspectFill,
                      fast: Bool = true) async -> UIImage? {
        await withCheckedContinuation { continuation in
            let options = PHImageRequestOptions()
            options.deliveryMode = .highQualityFormat
            options.resizeMode = fast ? .fast : .exact
            options.isNetworkAccessAllowed = true
            PHImageManager.default().requestImage(for: asset, targetSize: size, contentMode: contentMode,
                                                  options: options) { image, _ in
                continuation.resume(returning: image)
            }
        }
    }

    static func playerItem(for asset: PHAsset) async -> AVPlayerItem? {
        await withCheckedContinuation { continuation in
            let options = PHVideoRequestOptions()
            options.isNetworkAccessAllowed = true
            options.deliveryMode = .automatic
            PHImageManager.default().requestPlayerItem(forVideo: asset, options: options) { item, _ in
                continuation.resume(returning: item)
            }
        }
    }

    /// The original photo file (HEIC, JPEG, …) and its file extension.
    static func imageData(for asset: PHAsset) async -> (data: Data, ext: String)? {
        await withCheckedContinuation { continuation in
            let options = PHImageRequestOptions()
            options.isNetworkAccessAllowed = true
            options.deliveryMode = .highQualityFormat
            options.version = .current
            PHImageManager.default().requestImageDataAndOrientation(for: asset, options: options) { data, uti, _, _ in
                guard let data else {
                    continuation.resume(returning: nil)
                    return
                }
                let ext = uti.flatMap { UTType($0)?.preferredFilenameExtension } ?? "jpg"
                continuation.resume(returning: (data, ext))
            }
        }
    }

    /// Writes the video to a temporary file.
    static func exportVideo(_ asset: PHAsset) async -> URL? {
        let resources = PHAssetResource.assetResources(for: asset)
        guard let resource = resources.first(where: { $0.type == .fullSizeVideo })
                ?? resources.first(where: { $0.type == .video }) else { return nil }
        let ext = (resource.originalFilename as NSString).pathExtension
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathExtension(ext.isEmpty ? "mov" : ext)
        let options = PHAssetResourceRequestOptions()
        options.isNetworkAccessAllowed = true
        do {
            try await PHAssetResourceManager.default().writeData(for: resource, toFile: url, options: options)
            return url
        } catch {
            return nil
        }
    }
}

extension GalleryStore {
    /// Copies phone photos into the private vault. Returns the ones that were copied.
    func importAssets(_ assets: [PHAsset]) async -> [PHAsset] {
        guard !assets.isEmpty else { return [] }
        importProgress = ImportProgress(done: 0, total: assets.count)
        var copied: [PHAsset] = []
        var failures = 0
        for asset in assets {
            var item: MediaItem?
            if asset.mediaType == .video {
                if let url = await AssetLoader.exportVideo(asset) {
                    item = await ingest(fileAt: url, kind: .video, moveFile: true)
                }
            } else if let original = await AssetLoader.imageData(for: asset) {
                item = await ingest(data: original.data, fileExtension: original.ext)
            }
            if let item {
                insert(item)
                copied.append(asset)
            } else {
                failures += 1
            }
            importProgress?.done += 1
        }
        finishImport(failures: failures)
        return copied
    }
}
