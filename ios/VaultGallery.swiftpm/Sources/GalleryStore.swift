import Foundation
import Observation
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import AVFoundation

struct MediaItem: Codable, Identifiable, Hashable, Sendable {
    enum Kind: String, Codable, Sendable { case photo, video }

    let id: UUID
    var fileName: String
    var kind: Kind
    var addedAt: Date
    var isFavorite: Bool
    var duration: Double?
}

struct ImportProgress: Equatable {
    var done: Int
    var total: Int
}

/// Keeps photos and videos inside the app's private sandbox (Application Support/Vault),
/// with iOS Data Protection set to "complete": the files are encrypted whenever the device is locked.
/// Nothing is written to the Photos library or shown in the Files app.
@MainActor
@Observable
final class GalleryStore {
    private(set) var items: [MediaItem] = []   // newest first
    var importProgress: ImportProgress?
    var lastError: String?

    @ObservationIgnored let mediaDir: URL
    @ObservationIgnored let thumbDir: URL
    @ObservationIgnored private let indexURL: URL

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Vault", isDirectory: true)
        mediaDir = base.appendingPathComponent("Media", isDirectory: true)
        thumbDir = base.appendingPathComponent("Thumbnails", isDirectory: true)
        indexURL = base.appendingPathComponent("index.json")
        for dir in [mediaDir, thumbDir] {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true,
                                                     attributes: [.protectionKey: FileProtectionType.complete])
        }
        if let data = try? Data(contentsOf: indexURL),
           let saved = try? JSONDecoder().decode([MediaItem].self, from: data) {
            items = saved
        }
    }

    func url(for item: MediaItem) -> URL { mediaDir.appendingPathComponent(item.fileName) }
    func thumbnailURL(for item: MediaItem) -> URL { thumbDir.appendingPathComponent(item.id.uuidString + ".jpg") }

    var totalBytes: Int64 {
        items.reduce(0) { sum, item in
            let size = (try? FileManager.default.attributesOfItem(atPath: url(for: item).path)[.size] as? NSNumber)?.int64Value ?? 0
            return sum + size
        }
    }

    // MARK: Importing

    func importFromPhotos(_ picks: [PhotosPickerItem]) async {
        guard !picks.isEmpty else { return }
        importProgress = ImportProgress(done: 0, total: picks.count)
        var failures = 0
        for pick in picks {
            var added: MediaItem?
            if pick.supportedContentTypes.contains(where: { $0.conforms(to: .movie) }) {
                if let movie = try? await pick.loadTransferable(type: PickedMovie.self) {
                    added = await ingest(fileAt: movie.url, kind: .video, moveFile: true)
                }
            } else if let data = try? await pick.loadTransferable(type: Data.self) {
                let type = pick.supportedContentTypes.first { $0.conforms(to: .image) }
                added = await ingest(data: data, fileExtension: type?.preferredFilenameExtension ?? "jpg")
            }
            if let added { insert(added) } else { failures += 1 }
            importProgress?.done += 1
        }
        finishImport(failures: failures)
    }

    func importFromFiles(_ urls: [URL]) async {
        guard !urls.isEmpty else { return }
        importProgress = ImportProgress(done: 0, total: urls.count)
        var failures = 0
        for url in urls {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            let type = UTType(filenameExtension: url.pathExtension)
            let kind: MediaItem.Kind = (type?.conforms(to: .audiovisualContent) ?? false) ? .video : .photo
            if let added = await ingest(fileAt: url, kind: kind, moveFile: false) {
                insert(added)
            } else {
                failures += 1
            }
            importProgress?.done += 1
        }
        finishImport(failures: failures)
    }

    func finishImport(failures: Int) {
        importProgress = nil
        save()
        if failures > 0 {
            lastError = failures == 1 ? "1 item couldn't be imported." : "\(failures) items couldn't be imported."
        }
    }

    func insert(_ item: MediaItem) {
        items.insert(item, at: 0)
    }

    func ingest(data: Data, fileExtension: String) async -> MediaItem? {
        let mediaDir = mediaDir, thumbDir = thumbDir
        return await Task.detached(priority: .userInitiated) { () -> MediaItem? in
            let id = UUID()
            let name = "\(id.uuidString).\(fileExtension.lowercased())"
            let dest = mediaDir.appendingPathComponent(name)
            do {
                try data.write(to: dest, options: [.atomic, .completeFileProtection])
            } catch {
                return nil
            }
            let item = MediaItem(id: id, fileName: name, kind: .photo, addedAt: Date(), isFavorite: false, duration: nil)
            await Thumbnailer.makeThumbnail(source: dest, kind: .photo,
                                            destination: thumbDir.appendingPathComponent(id.uuidString + ".jpg"))
            return item
        }.value
    }

    func ingest(fileAt source: URL, kind: MediaItem.Kind, moveFile: Bool) async -> MediaItem? {
        let mediaDir = mediaDir, thumbDir = thumbDir
        return await Task.detached(priority: .userInitiated) { () -> MediaItem? in
            let id = UUID()
            let ext = source.pathExtension.isEmpty ? (kind == .video ? "mov" : "jpg") : source.pathExtension.lowercased()
            let name = "\(id.uuidString).\(ext)"
            let dest = mediaDir.appendingPathComponent(name)
            do {
                if moveFile {
                    try FileManager.default.moveItem(at: source, to: dest)
                } else {
                    try FileManager.default.copyItem(at: source, to: dest)
                }
                try FileManager.default.setAttributes([.protectionKey: FileProtectionType.complete], ofItemAtPath: dest.path)
            } catch {
                return nil
            }
            var duration: Double?
            if kind == .video {
                if let time = try? await AVURLAsset(url: dest).load(.duration), time.isNumeric {
                    duration = time.seconds
                }
            }
            await Thumbnailer.makeThumbnail(source: dest, kind: kind,
                                            destination: thumbDir.appendingPathComponent(id.uuidString + ".jpg"))
            return MediaItem(id: id, fileName: name, kind: kind, addedAt: Date(), isFavorite: false, duration: duration)
        }.value
    }

    // MARK: Editing

    func setFavorite(_ ids: Set<UUID>, to value: Bool) {
        for index in items.indices where ids.contains(items[index].id) {
            items[index].isFavorite = value
        }
        save()
    }

    func toggleFavorite(_ id: UUID) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        items[index].isFavorite.toggle()
        save()
    }

    func delete(_ ids: Set<UUID>) {
        for item in items where ids.contains(item.id) {
            try? FileManager.default.removeItem(at: url(for: item))
            try? FileManager.default.removeItem(at: thumbnailURL(for: item))
        }
        items.removeAll { ids.contains($0.id) }
        save()
    }

    func eraseAll() {
        try? FileManager.default.removeItem(at: mediaDir)
        try? FileManager.default.removeItem(at: thumbDir)
        try? FileManager.default.removeItem(at: indexURL)
        for dir in [mediaDir, thumbDir] {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true,
                                                     attributes: [.protectionKey: FileProtectionType.complete])
        }
        ImageLoader.cache.removeAllObjects()
        items = []
    }

    private func save() {
        guard let data = try? JSONEncoder().encode(items) else { return }
        try? data.write(to: indexURL, options: [.atomic, .completeFileProtection])
    }
}

/// Receives a video from the Photos picker as a temporary file.
struct PickedMovie: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .movie) { received in
            let ext = received.file.pathExtension.isEmpty ? "mov" : received.file.pathExtension
            let copy = FileManager.default.temporaryDirectory
                .appendingPathComponent(UUID().uuidString)
                .appendingPathExtension(ext)
            try FileManager.default.copyItem(at: received.file, to: copy)
            return PickedMovie(url: copy)
        }
    }
}
