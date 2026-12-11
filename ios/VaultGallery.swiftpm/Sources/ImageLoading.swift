import UIKit
import ImageIO
import AVFoundation

enum Thumbnailer {
    static func makeThumbnail(source: URL, kind: MediaItem.Kind, destination: URL, maxPixel: CGFloat = 480) async {
        var image: CGImage?
        switch kind {
        case .photo:
            image = downsample(source, maxPixel: maxPixel)
        case .video:
            let generator = AVAssetImageGenerator(asset: AVURLAsset(url: source))
            generator.appliesPreferredTrackTransform = true
            generator.maximumSize = CGSize(width: maxPixel, height: maxPixel)
            image = try? await generator.image(at: CMTime(seconds: 0.5, preferredTimescale: 600)).image
            if image == nil {
                image = try? await generator.image(at: .zero).image
            }
        }
        guard let image, let data = UIImage(cgImage: image).jpegData(compressionQuality: 0.8) else { return }
        try? data.write(to: destination, options: [.atomic, .completeFileProtection])
    }

    /// Decodes an image no larger than `maxPixel` on its longest side, already rotated upright.
    static func downsample(_ url: URL, maxPixel: CGFloat) -> CGImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary) else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}

enum ImageLoader {
    static let cache: NSCache<NSURL, UIImage> = {
        let cache = NSCache<NSURL, UIImage>()
        cache.countLimit = 400
        return cache
    }()

    @MainActor
    static func thumbnail(for item: MediaItem, in store: GalleryStore) async -> UIImage? {
        let thumbURL = store.thumbnailURL(for: item)
        if let cached = cache.object(forKey: thumbURL as NSURL) { return cached }
        let source = store.url(for: item)
        let kind = item.kind
        let image = await Task.detached(priority: .userInitiated) { () -> UIImage? in
            if !FileManager.default.fileExists(atPath: thumbURL.path) {
                await Thumbnailer.makeThumbnail(source: source, kind: kind, destination: thumbURL)
            }
            return UIImage(contentsOfFile: thumbURL.path)?.preparingForDisplay()
        }.value
        if let image { cache.setObject(image, forKey: thumbURL as NSURL) }
        return image
    }

    /// A screen-sized version of a photo for the full-screen viewer.
    static func fullImage(at url: URL) async -> UIImage? {
        await Task.detached(priority: .userInitiated) { () -> UIImage? in
            guard let cg = Thumbnailer.downsample(url, maxPixel: 4096) else { return nil }
            return UIImage(cgImage: cg)
        }.value
    }
}
