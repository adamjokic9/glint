import SwiftUI
import AppKit

/// Small image loader with an in-memory cache plus URLCache on disk, so logos and posters
/// don't re-download every time a list scrolls.
@MainActor
final class ImageLoader {
    static let shared = ImageLoader()
    private let memory = NSCache<NSString, NSImage>()
    private let session: URLSession
    private let urlCache = URLCache(memoryCapacity: 16 << 20, diskCapacity: 200 << 20)

    func clear() {
        memory.removeAllObjects()
        urlCache.removeAllCachedResponses()
    }

    init() {
        memory.totalCostLimit = 128 << 20   // bytes of decoded pictures
        let cfg = URLSessionConfiguration.default
        cfg.urlCache = urlCache
        cfg.requestCachePolicy = .returnCacheDataElseLoad
        cfg.timeoutIntervalForRequest = 15
        session = URLSession(configuration: cfg)
    }

    /// The same picture is kept once per size: a small logo must not stand in for a large backdrop.
    private func key(_ url: URL, _ maxPixel: CGFloat) -> NSString { "\(Int(maxPixel)) \(url.absoluteString)" as NSString }

    func cached(_ url: URL, maxPixel: CGFloat) -> NSImage? { memory.object(forKey: key(url, maxPixel)) }

    func load(_ url: URL, maxPixel: CGFloat) async -> NSImage? {
        if let hit = cached(url, maxPixel: maxPixel) { return hit }
        guard let (data, _) = try? await session.data(from: url) else { return nil }
        let img = await Task.detached(priority: .utility) { Self.downsample(data, maxPixel: maxPixel) }.value
        if let img { memory.setObject(img, forKey: key(url, maxPixel), cost: Int(img.size.width * img.size.height) * 4) }
        return img
    }

    nonisolated private static func downsample(_ data: Data, maxPixel: CGFloat) -> NSImage? {
        guard let src = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let opts: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel,
            kCGImageSourceCreateThumbnailWithTransform: true,
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary) else { return nil }
        return NSImage(cgImage: cg, size: .zero)
    }
}

struct RemoteImage: View {
    let url: String
    var maxPixel: CGFloat = 200
    var contentMode: ContentMode = .fit
    @State private var image: NSImage?

    var body: some View {
        ZStack {
            if let image {
                Image(nsImage: image).resizable().aspectRatio(contentMode: contentMode)
            } else {
                Theme.text.opacity(0.04)
            }
        }
        .task(id: url) {
            guard let u = URL(string: url), !url.isEmpty else { image = nil; return }
            if let hit = ImageLoader.shared.cached(u, maxPixel: maxPixel) { image = hit; return }
            image = await ImageLoader.shared.load(u, maxPixel: maxPixel)
        }
    }
}
