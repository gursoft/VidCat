import UIKit
import AVFoundation
import CoreImage
import Photos
import PhotosUI
import UniformTypeIdentifiers
import StoreKit
import ComposeApp

/// iOS side of the editor: photo/audio pickers, AVFoundation decode and encode, Photos export.
/// Implements the Kotlin `IosBridge` interface (composeApp/src/iosMain/.../IosBridge.kt).
/// Media methods are called by Kotlin on background threads; pickers and audio* on the main thread.
final class PlatformBridge: NSObject, IosBridge, PHPickerViewControllerDelegate, UIDocumentPickerDelegate {

    // MARK: - Environment

    func languageCode() -> String {
        guard let first = Locale.preferredLanguages.first else { return "en" }
        return String(first.prefix(2))
    }

    func appDirectory() -> String {
        let url = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url.path
    }

    func cacheDirectory() -> String {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].path
    }

    private func mediaDirectory() -> URL {
        let url = URL(fileURLWithPath: appDirectory()).appendingPathComponent("media", isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    // MARK: - Pickers

    private var pickCallback: PickCallback?

    func pickMedia(kind: Int32, callback: PickCallback) {
        pickCallback = callback
        guard let top = Self.topViewController() else {
            finishPick([])
            return
        }
        if kind == 0 {
            var config = PHPickerConfiguration()
            config.selectionLimit = 0
            config.filter = .any(of: [.videos, .images])
            config.preferredAssetRepresentationMode = .current
            let picker = PHPickerViewController(configuration: config)
            picker.delegate = self
            top.present(picker, animated: true)
        } else {
            let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.audio], asCopy: true)
            picker.allowsMultipleSelection = true
            picker.delegate = self
            top.present(picker, animated: true)
        }
    }

    private func finishPick(_ paths: [String]) {
        let cb = pickCallback
        pickCallback = nil
        cb?.onPicked(paths: paths)
    }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)
        if results.isEmpty { finishPick([]); return }
        let dir = mediaDirectory()
        let group = DispatchGroup()
        let lock = NSLock()
        var paths = [String?](repeating: nil, count: results.count)
        let stamp = Int(Date().timeIntervalSince1970 * 1000)
        for (i, result) in results.enumerated() {
            let provider = result.itemProvider
            let isMovie = provider.hasItemConformingToTypeIdentifier(UTType.movie.identifier)
            let type = isMovie ? UTType.movie : UTType.image
            group.enter()
            provider.loadFileRepresentation(forTypeIdentifier: type.identifier) { url, _ in
                defer { group.leave() }
                guard let url = url else { return }
                let ext = url.pathExtension.isEmpty ? (isMovie ? "mov" : "jpg") : url.pathExtension.lowercased()
                let dest = dir.appendingPathComponent("\(stamp)_\(i).\(ext)")
                do {
                    try? FileManager.default.removeItem(at: dest)
                    try FileManager.default.copyItem(at: url, to: dest)
                    lock.lock(); paths[i] = dest.path; lock.unlock()
                } catch {}
            }
        }
        group.notify(queue: .main) { [weak self] in self?.finishPick(paths.compactMap { $0 }) }
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        let dir = mediaDirectory()
        let stamp = Int(Date().timeIntervalSince1970 * 1000)
        var paths: [String] = []
        for (i, url) in urls.enumerated() {
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            let ext = url.pathExtension.isEmpty ? "m4a" : url.pathExtension.lowercased()
            let dest = dir.appendingPathComponent("\(stamp)_\(i).\(ext)")
            if (try? FileManager.default.copyItem(at: url, to: dest)) != nil { paths.append(dest.path) }
        }
        finishPick(paths)
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        finishPick([])
    }

    private static func topViewController() -> UIViewController? {
        let windows = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap { $0.windows }
        var vc = (windows.first { $0.isKeyWindow } ?? windows.first)?.rootViewController
        while let presented = vc?.presentedViewController { vc = presented }
        return vc
    }

    // MARK: - Probing and decoding

    private static let imageExtensions: Set<String> = ["jpg", "jpeg", "png", "heic", "heif", "gif", "webp", "bmp", "tif", "tiff"]

    // Called from Kotlin worker threads, which never drain an autorelease pool; without one per call,
    // AVFoundation and Core Image temporaries pile up until iOS ends the app.
    func probe(path: String) -> IosMediaInfo? {
        autoreleasepool { probeBody(path: path) }
    }

    private func probeBody(path: String) -> IosMediaInfo? {
        let url = URL(fileURLWithPath: path)
        if Self.imageExtensions.contains(url.pathExtension.lowercased()) {
            guard let img = UIImage(contentsOfFile: path) else { return nil }
            return IosMediaInfo(kind: 1, durationMs: 0,
                                width: Int32(img.size.width * img.scale), height: Int32(img.size.height * img.scale), hasAudio: false)
        }
        let asset = AVURLAsset(url: url)
        let seconds = CMTimeGetSeconds(asset.duration)
        guard seconds.isFinite, seconds > 0 else { return nil }
        let hasAudio = !asset.tracks(withMediaType: .audio).isEmpty
        if let video = asset.tracks(withMediaType: .video).first {
            let size = video.naturalSize.applying(video.preferredTransform)
            return IosMediaInfo(kind: 0, durationMs: Int64(seconds * 1000),
                                width: Int32(abs(size.width)), height: Int32(abs(size.height)), hasAudio: hasAudio)
        }
        return IosMediaInfo(kind: 2, durationMs: Int64(seconds * 1000), width: 0, height: 0, hasAudio: hasAudio)
    }

    private final class Generator {
        let generator: AVAssetImageGenerator
        let lock = NSLock()
        init(path: String) {
            generator = AVAssetImageGenerator(asset: AVURLAsset(url: URL(fileURLWithPath: path)))
            generator.appliesPreferredTrackTransform = true
        }
    }

    private let generatorsLock = NSLock()
    private var generators: [String: Generator] = [:]

    private func generator(for path: String) -> Generator {
        generatorsLock.lock()
        defer { generatorsLock.unlock() }
        if let g = generators[path] { return g }
        if generators.count > 12 { generators.removeAll() }
        let g = Generator(path: path)
        generators[path] = g
        return g
    }

    /// Decodes a video front to back. Playback and export ask for frames in time order, so each frame
    /// costs one decode step instead of a seek from the previous key frame.
    private final class SequentialReader {
        let asset: AVURLAsset
        let track: AVAssetTrack?
        let orientation: CGImagePropertyOrientation
        let lock = NSLock()
        private var reader: AVAssetReader?
        private var output: AVAssetReaderTrackOutput?
        private var current: CVPixelBuffer?
        private var currentPts = -1.0
        private var lookahead: CMSampleBuffer?
        private var ended = false

        init(path: String) {
            asset = AVURLAsset(url: URL(fileURLWithPath: path))
            track = asset.tracks(withMediaType: .video).first
            let t = track?.preferredTransform ?? .identity
            let angle = atan2(t.b, t.a) * 180 / .pi
            switch Int((angle / 90).rounded()) {
            case 1: orientation = .right
            case -1: orientation = .left
            case 2, -2: orientation = .down
            default: orientation = .up
            }
        }

        private func restart(at seconds: Double) -> Bool {
            reader?.cancelReading()
            reader = nil; output = nil; current = nil; lookahead = nil; currentPts = -1; ended = false
            guard let track = track, let r = try? AVAssetReader(asset: asset) else { return false }
            let out = AVAssetReaderTrackOutput(track: track, outputSettings: [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            ])
            out.alwaysCopiesSampleData = false
            guard r.canAdd(out) else { return false }
            r.add(out)
            r.timeRange = CMTimeRange(start: CMTime(seconds: max(0, seconds), preferredTimescale: 600), duration: .positiveInfinity)
            guard r.startReading() else { return false }
            reader = r; output = out
            return true
        }

        /// The frame on screen at [seconds]. [backTolerance] allows reusing the current frame when the
        /// request is slightly behind it, which happens when two preview requests finish out of order.
        func frame(at seconds: Double, backTolerance: Double) -> CVPixelBuffer? {
            let behind = current != nil && seconds < currentPts - 0.001
            let farAhead = current != nil && seconds > currentPts + 1.5
            if reader == nil || reader?.status == .failed || farAhead || (behind && currentPts - seconds > backTolerance) {
                guard restart(at: seconds) else { return nil }
            } else if behind {
                return current
            }
            while !ended {
                if lookahead == nil {
                    guard let out = output, reader?.status == .reading, let next = out.copyNextSampleBuffer() else { ended = true; break }
                    if CMSampleBufferGetImageBuffer(next) == nil { continue }
                    lookahead = next
                }
                guard let next = lookahead else { break }
                let pts = CMSampleBufferGetPresentationTimeStamp(next).seconds
                if current == nil || pts <= seconds + 0.0005 {
                    current = CMSampleBufferGetImageBuffer(next)
                    currentPts = pts
                    lookahead = nil
                } else {
                    break
                }
            }
            return current
        }
    }

    private let readersLock = NSLock()
    private var readers: [String: SequentialReader] = [:]

    private func sequentialReader(for path: String) -> SequentialReader {
        readersLock.lock()
        defer { readersLock.unlock() }
        if let r = readers[path] { return r }
        if readers.count > 6 { readers.removeAll() }
        let r = SequentialReader(path: path)
        readers[path] = r
        return r
    }

    private let ciContext = CIContext(options: [.cacheIntermediates: false])

    private func frame(from image: CIImage, maxSide: Int32) -> IosFrame? {
        var img = image
        let longer = max(img.extent.width, img.extent.height)
        guard longer > 0 else { return nil }
        let scale = min(1, CGFloat(maxSide) / longer)
        if scale < 1 { img = img.transformed(by: CGAffineTransform(scaleX: scale, y: scale)) }
        img = img.transformed(by: CGAffineTransform(translationX: -img.extent.origin.x, y: -img.extent.origin.y))
        let w = max(1, Int(img.extent.width.rounded(.down)))
        let h = max(1, Int(img.extent.height.rounded(.down)))
        var data = Data(count: w * h * 4)
        data.withUnsafeMutableBytes { (ptr: UnsafeMutableRawBufferPointer) in
            guard let base = ptr.baseAddress else { return }
            ciContext.render(img, toBitmap: base, rowBytes: w * 4,
                             bounds: CGRect(x: 0, y: 0, width: w, height: h),
                             format: .BGRA8, colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        }
        return IosFrame(width: Int32(w), height: Int32(h), pixels: data)
    }

    // Called from Kotlin worker threads, which never drain an autorelease pool; without one per call,
    // AVFoundation and Core Image temporaries pile up until iOS ends the app.
    func videoFrame(path: String, timeMs: Int64, maxSide: Int32, mode: Int32) -> IosFrame? {
        autoreleasepool { videoFrameBody(path: path, timeMs: timeMs, maxSide: maxSide, mode: mode) }
    }

    private func videoFrameBody(path: String, timeMs: Int64, maxSide: Int32, mode: Int32) -> IosFrame? {
        let seconds = Double(timeMs) / 1000
        if mode != 0 {
            let r = sequentialReader(for: path)
            r.lock.lock()
            let buffer = r.frame(at: seconds, backTolerance: mode == 1 ? 0.3 : 0)
            let orientation = r.orientation
            r.lock.unlock()
            if let pb = buffer {
                return frame(from: CIImage(cvPixelBuffer: pb).oriented(orientation), maxSide: maxSide)
            }
        }
        // Thumbnails, and a fallback if the reader can't open the file.
        let g = generator(for: path)
        g.lock.lock()
        defer { g.lock.unlock() }
        g.generator.maximumSize = CGSize(width: CGFloat(maxSide), height: CGFloat(maxSide))
        let tolerance = mode == 0 ? CMTime(value: 1, timescale: 4) : CMTime(value: 1, timescale: 30)
        g.generator.requestedTimeToleranceBefore = tolerance
        g.generator.requestedTimeToleranceAfter = tolerance
        guard let cg = try? g.generator.copyCGImage(at: CMTime(value: timeMs, timescale: 1000), actualTime: nil) else { return nil }
        return frame(from: CIImage(cgImage: cg), maxSide: maxSide)
    }

    // Called from Kotlin worker threads, which never drain an autorelease pool; without one per call,
    // AVFoundation and Core Image temporaries pile up until iOS ends the app.
    func loadImage(path: String, maxSide: Int32) -> Data? {
        autoreleasepool { loadImageBody(path: path, maxSide: maxSide) }
    }

    private func loadImageBody(path: String, maxSide: Int32) -> Data? {
        guard let img = UIImage(contentsOfFile: path) else { return nil }
        let w = img.size.width, h = img.size.height
        let s = min(1, CGFloat(maxSide) / max(w, h))
        let size = CGSize(width: max(1, (w * s).rounded()), height: max(1, (h * s).rounded()))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let out = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            img.draw(in: CGRect(origin: .zero, size: size))
        }
        return out.pngData()
    }

    // Called from Kotlin worker threads, which never drain an autorelease pool; without one per call,
    // AVFoundation and Core Image temporaries pile up until iOS ends the app.
    func decodeAudio(path: String) -> Data? {
        autoreleasepool { decodeAudioBody(path: path) }
    }

    private func decodeAudioBody(path: String) -> Data? {
        let asset = AVURLAsset(url: URL(fileURLWithPath: path))
        guard let track = asset.tracks(withMediaType: .audio).first,
              let reader = try? AVAssetReader(asset: asset) else { return nil }
        let settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVSampleRateKey: 44100,
            AVNumberOfChannelsKey: 2,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ]
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { return nil }
        reader.add(output)
        guard reader.startReading() else { return nil }
        var data = Data()
        while let sample = output.copyNextSampleBuffer() {
            guard let block = CMSampleBufferGetDataBuffer(sample) else { continue }
            let length = CMBlockBufferGetDataLength(block)
            var chunk = Data(count: length)
            chunk.withUnsafeMutableBytes { ptr in
                _ = CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: length, destination: ptr.baseAddress!)
            }
            data.append(chunk)
        }
        return data.isEmpty ? nil : data
    }

    // MARK: - Writer
    //
    // Video and audio are written to two separate files, then combined without re-encoding.
    // A single AVAssetWriter with both inputs needs the two streams interleaved closely and can
    // stall when one runs ahead; separate writers never wait on each other.

    private var videoWriter: AVAssetWriter?
    private var audioWriter: AVAssetWriter?
    private var videoInput: AVAssetWriterInput?
    private var audioInput: AVAssetWriterInput?
    private var adaptor: AVAssetWriterInputPixelBufferAdaptor?
    private var audioFormat: CMAudioFormatDescription?
    private var writerWidth = 0
    private var writerHeight = 0
    private var videoFinished = false
    private var finalPath = ""
    private var lastError: String?

    func lastWriterError() -> String? { lastError }

    private func tempURL(_ suffix: String) -> URL {
        URL(fileURLWithPath: finalPath + suffix)
    }

    func startWriter(path: String, width: Int32, height: Int32, fps: Int32, bitrate: Int32, withAudio: Bool) -> Bool {
        lastError = nil
        finalPath = path
        for u in [URL(fileURLWithPath: path), tempURL(".video.mp4"), tempURL(".audio.m4a")] { try? FileManager.default.removeItem(at: u) }
        do {
            let vw = try AVAssetWriter(outputURL: tempURL(".video.mp4"), fileType: .mp4)
            let videoSettings: [String: Any] = [
                AVVideoCodecKey: AVVideoCodecType.h264,
                AVVideoWidthKey: Int(width),
                AVVideoHeightKey: Int(height),
                AVVideoCompressionPropertiesKey: [
                    AVVideoAverageBitRateKey: Int(bitrate),
                    AVVideoExpectedSourceFrameRateKey: Int(fps),
                    AVVideoMaxKeyFrameIntervalKey: Int(fps),
                    AVVideoProfileLevelKey: AVVideoProfileLevelH264HighAutoLevel,
                ] as [String: Any],
            ]
            let vIn = AVAssetWriterInput(mediaType: .video, outputSettings: videoSettings)
            vIn.expectsMediaDataInRealTime = false
            let attributes: [String: Any] = [
                kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
                kCVPixelBufferWidthKey as String: Int(width),
                kCVPixelBufferHeightKey as String: Int(height),
            ]
            let ad = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: vIn, sourcePixelBufferAttributes: attributes)
            guard vw.canAdd(vIn) else { lastError = "video input rejected"; return false }
            vw.add(vIn)
            guard vw.startWriting() else { lastError = vw.error?.localizedDescription ?? "video writer"; return false }
            vw.startSession(atSourceTime: .zero)
            videoWriter = vw; videoInput = vIn; adaptor = ad

            if withAudio {
                let aw = try AVAssetWriter(outputURL: tempURL(".audio.m4a"), fileType: .m4a)
                let audioSettings: [String: Any] = [
                    AVFormatIDKey: kAudioFormatMPEG4AAC,
                    AVSampleRateKey: 44100,
                    AVNumberOfChannelsKey: 2,
                    AVEncoderBitRateKey: 192_000,
                ]
                let aIn = AVAssetWriterInput(mediaType: .audio, outputSettings: audioSettings)
                aIn.expectsMediaDataInRealTime = false
                if aw.canAdd(aIn) {
                    aw.add(aIn)
                    var asbd = AudioStreamBasicDescription(
                        mSampleRate: 44100, mFormatID: kAudioFormatLinearPCM,
                        mFormatFlags: kLinearPCMFormatFlagIsSignedInteger | kLinearPCMFormatFlagIsPacked,
                        mBytesPerPacket: 4, mFramesPerPacket: 1, mBytesPerFrame: 4,
                        mChannelsPerFrame: 2, mBitsPerChannel: 16, mReserved: 0)
                    var format: CMAudioFormatDescription?
                    CMAudioFormatDescriptionCreate(allocator: kCFAllocatorDefault, asbd: &asbd, layoutSize: 0, layout: nil,
                                                   magicCookieSize: 0, magicCookie: nil, extensions: nil, formatDescriptionOut: &format)
                    if aw.startWriting() {
                        aw.startSession(atSourceTime: .zero)
                        audioWriter = aw; audioInput = aIn; audioFormat = format
                    }
                }
            }
        } catch {
            lastError = error.localizedDescription
            return false
        }
        writerWidth = Int(width)
        writerHeight = Int(height)
        videoFinished = false
        return true
    }

    private func waitUntilReady(_ input: AVAssetWriterInput, writer: AVAssetWriter, timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while !input.isReadyForMoreMediaData {
            if writer.status == .failed || Date() > deadline { return false }
            usleep(2000)
        }
        return true
    }

    // Called from Kotlin worker threads, which never drain an autorelease pool; without one per call,
    // AVFoundation and Core Image temporaries pile up until iOS ends the app.
    func appendVideoFrame(bgra: Data, ptsUs: Int64) -> Bool {
        autoreleasepool { appendVideoFrameBody(bgra: bgra, ptsUs: ptsUs) }
    }

    private func appendVideoFrameBody(bgra: Data, ptsUs: Int64) -> Bool {
        guard let w = videoWriter, let input = videoInput, let ad = adaptor else { lastError = "writer not started"; return false }
        guard waitUntilReady(input, writer: w, timeout: 15) else {
            lastError = w.error?.localizedDescription ?? "video input not ready"
            return false
        }
        var out: CVPixelBuffer?
        if let pool = ad.pixelBufferPool {
            CVPixelBufferPoolCreatePixelBuffer(nil, pool, &out)
        } else {
            CVPixelBufferCreate(nil, writerWidth, writerHeight, kCVPixelFormatType_32BGRA, nil, &out)
        }
        guard let pb = out else { lastError = "pixel buffer"; return false }
        CVPixelBufferLockBaseAddress(pb, [])
        if let dst = CVPixelBufferGetBaseAddress(pb) {
            let dstRow = CVPixelBufferGetBytesPerRow(pb)
            let srcRow = writerWidth * 4
            let rows = min(writerHeight, bgra.count / max(1, srcRow))
            bgra.withUnsafeBytes { (src: UnsafeRawBufferPointer) in
                guard let base = src.baseAddress else { return }
                for y in 0..<rows {
                    memcpy(dst + y * dstRow, base + y * srcRow, min(srcRow, dstRow))
                }
            }
        }
        CVPixelBufferUnlockBaseAddress(pb, [])
        let ok = ad.append(pb, withPresentationTime: CMTime(value: ptsUs, timescale: 1_000_000))
        if !ok || w.status == .failed {
            lastError = w.error?.localizedDescription ?? "append failed"
            return false
        }
        return true
    }

    // Called from Kotlin worker threads, which never drain an autorelease pool; without one per call,
    // AVFoundation and Core Image temporaries pile up until iOS ends the app.
    func appendAudio(pcm: Data, startFrame: Int64) -> Bool {
        autoreleasepool { appendAudioBody(pcm: pcm, startFrame: startFrame) }
    }

    private func appendAudioBody(pcm: Data, startFrame: Int64) -> Bool {
        guard let aw = audioWriter, let input = audioInput, let format = audioFormat, !pcm.isEmpty else { return true }
        guard waitUntilReady(input, writer: aw, timeout: 5) else { return aw.status == .failed }
        var block: CMBlockBuffer?
        guard CMBlockBufferCreateWithMemoryBlock(allocator: kCFAllocatorDefault, memoryBlock: nil, blockLength: pcm.count,
                                                 blockAllocator: kCFAllocatorDefault, customBlockSource: nil, offsetToData: 0,
                                                 dataLength: pcm.count, flags: 0, blockBufferOut: &block) == kCMBlockBufferNoErr,
              let buffer = block else { return true }
        let copied = pcm.withUnsafeBytes { ptr -> OSStatus in
            CMBlockBufferReplaceDataBytes(with: ptr.baseAddress!, blockBuffer: buffer, offsetIntoDestination: 0, dataLength: pcm.count)
        }
        guard copied == kCMBlockBufferNoErr else { return true }
        var sample: CMSampleBuffer?
        let status = CMAudioSampleBufferCreateReadyWithPacketDescriptions(
            allocator: kCFAllocatorDefault, dataBuffer: buffer, formatDescription: format,
            sampleCount: pcm.count / 4, presentationTimeStamp: CMTime(value: startFrame, timescale: 44100),
            packetDescriptions: nil, sampleBufferOut: &sample)
        guard status == noErr, let s = sample else { return true }
        input.append(s)
        return true
    }

    func markVideoFinished() {
        guard !videoFinished, videoWriter?.status == .writing else { return }
        videoInput?.markAsFinished()
        videoFinished = true
    }

    private func finish(_ writer: AVAssetWriter?) {
        guard let w = writer, w.status == .writing else { return }
        let done = DispatchSemaphore(value: 0)
        w.finishWriting { done.signal() }
        done.wait()
    }

    func finishWriter() -> Bool {
        guard let vw = videoWriter else { lastError = "writer not started"; return false }
        markVideoFinished()
        finish(vw)
        audioInput?.markAsFinished()
        finish(audioWriter)
        defer { resetWriter() }
        guard vw.status == .completed else {
            lastError = vw.error?.localizedDescription ?? "video writer did not complete"
            return false
        }
        let videoURL = tempURL(".video.mp4")
        let output = URL(fileURLWithPath: finalPath)
        guard let aw = audioWriter, aw.status == .completed else {
            do { try FileManager.default.moveItem(at: videoURL, to: output); return true }
            catch { lastError = error.localizedDescription; return false }
        }
        // Combine the H.264 video and AAC audio without re-encoding.
        let videoAsset = AVURLAsset(url: videoURL)
        let audioAsset = AVURLAsset(url: tempURL(".audio.m4a"))
        let composition = AVMutableComposition()
        let duration = videoAsset.duration
        do {
            if let vt = videoAsset.tracks(withMediaType: .video).first,
               let ct = composition.addMutableTrack(withMediaType: .video, preferredTrackID: kCMPersistentTrackID_Invalid) {
                try ct.insertTimeRange(CMTimeRange(start: .zero, duration: duration), of: vt, at: .zero)
            }
            if let at = audioAsset.tracks(withMediaType: .audio).first,
               let ct = composition.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) {
                let audioDuration = CMTimeMinimum(duration, audioAsset.duration)
                try ct.insertTimeRange(CMTimeRange(start: .zero, duration: audioDuration), of: at, at: .zero)
            }
        } catch {
            lastError = error.localizedDescription
            try? FileManager.default.moveItem(at: videoURL, to: output)
            return true
        }
        guard let export = AVAssetExportSession(asset: composition, presetName: AVAssetExportPresetPassthrough) else {
            try? FileManager.default.moveItem(at: videoURL, to: output)
            return true
        }
        export.outputURL = output
        export.outputFileType = .mp4
        let done = DispatchSemaphore(value: 0)
        export.exportAsynchronously { done.signal() }
        done.wait()
        if export.status == .completed {
            try? FileManager.default.removeItem(at: videoURL)
            try? FileManager.default.removeItem(at: tempURL(".audio.m4a"))
            return true
        }
        lastError = export.error?.localizedDescription ?? "combine failed"
        // Fall back to the silent video rather than losing the export.
        try? FileManager.default.removeItem(at: output)
        try? FileManager.default.moveItem(at: videoURL, to: output)
        return true
    }

    func cancelWriter() {
        if videoWriter?.status == .writing { videoWriter?.cancelWriting() }
        if audioWriter?.status == .writing { audioWriter?.cancelWriting() }
        resetWriter()
    }

    private func resetWriter() {
        videoWriter = nil
        audioWriter = nil
        videoInput = nil
        audioInput = nil
        adaptor = nil
        audioFormat = nil
    }

    func saveToPhotos(path: String) -> Bool {
        let wait = DispatchSemaphore(value: 0)
        var status = PHAuthorizationStatus.notDetermined
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { s in
            status = s
            wait.signal()
        }
        wait.wait()
        guard status == .authorized || status == .limited else { return false }
        var saved = false
        PHPhotoLibrary.shared().performChanges({
            PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: URL(fileURLWithPath: path))
        }) { success, _ in
            saved = success
            wait.signal()
        }
        wait.wait()
        if saved { try? FileManager.default.removeItem(atPath: path) }
        return saved
    }

    // MARK: - Files

    private func ensureParent(_ path: String) {
        let parent = URL(fileURLWithPath: path).deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: parent, withIntermediateDirectories: true)
    }

    func readText(path: String) -> String? { try? String(contentsOfFile: path, encoding: .utf8) }

    func writeText(path: String, text: String) {
        ensureParent(path)
        try? text.write(toFile: path, atomically: true, encoding: .utf8)
    }

    func writeData(path: String, data: Data) {
        ensureParent(path)
        try? data.write(to: URL(fileURLWithPath: path), options: .atomic)
    }

    func listFiles(dir: String) -> [String] { (try? FileManager.default.contentsOfDirectory(atPath: dir)) ?? [] }

    func deleteFile(path: String) { try? FileManager.default.removeItem(atPath: path) }

    // MARK: - Store (StoreKit 2)

    private var storeListener: IosStoreListener?
    private var storeIds: Set<String> = []
    private var storeProducts: [String: Product] = [:]
    private var storeUpdates: Task<Void, Never>?

    private func onMain(_ block: @escaping () -> Void) { DispatchQueue.main.async(execute: block) }

    func storeStart(productIds: [String], listener: IosStoreListener) {
        storeListener = listener
        storeIds = Set(productIds)
        storeUpdates?.cancel()
        // Purchases made elsewhere (another device, Ask to Buy, renewals, refunds) arrive here.
        storeUpdates = Task.detached { [weak self] in
            for await result in Transaction.updates {
                if case .verified(let transaction) = result { await transaction.finish() }
                await self?.refreshEntitlement()
            }
        }
        Task {
            await self.loadProducts()
            await self.refreshEntitlement()
        }
    }

    private func loadProducts() async {
        guard let products = try? await Product.products(for: Array(storeIds)) else { return }
        var ids: [String] = []
        var prices: [String] = []
        for p in products {
            storeProducts[p.id] = p
            ids.append(p.id)
            prices.append(p.displayPrice)
        }
        onMain { self.storeListener?.onProducts(ids: ids, prices: prices) }
    }

    @discardableResult
    private func refreshEntitlement() async -> Bool {
        var pro = false
        for await result in Transaction.currentEntitlements {
            if case .verified(let t) = result, storeIds.contains(t.productID), t.revocationDate == nil {
                if let exp = t.expirationDate, exp < Date() { continue }
                pro = true
            }
        }
        let value = pro
        onMain { self.storeListener?.onEntitlement(pro: value) }
        return pro
    }

    private func finish(_ outcome: String) {
        onMain { self.storeListener?.onFinished(outcome: outcome) }
    }

    func storeBuy(productId: String) {
        Task {
            var product = storeProducts[productId]
            if product == nil {
                product = try? await Product.products(for: [productId]).first
            }
            guard let p = product else { finish("unavailable"); return }
            do {
                switch try await p.purchase() {
                case .success(let verification):
                    if case .verified(let transaction) = verification {
                        await transaction.finish()
                        await refreshEntitlement()
                        finish("purchased")
                    } else {
                        finish("unavailable")
                    }
                case .userCancelled:
                    finish("cancelled")
                case .pending:
                    finish("pending")
                @unknown default:
                    finish("cancelled")
                }
            } catch {
                finish(error.localizedDescription)
            }
        }
    }

    func storeRestore() {
        Task {
            do { try await AppStore.sync() } catch {
                // Cancelling the Apple ID sign-in lands here; still report what this device knows.
            }
            let pro = await refreshEntitlement()
            finish(pro ? "restored" : "nothing")
        }
    }

    // MARK: - Preview audio

    private var player: AVAudioPlayer?

    func audioLoad(path: String) {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        player = try? AVAudioPlayer(contentsOf: URL(fileURLWithPath: path))
        player?.prepareToPlay()
    }

    func audioPlay(fromMs: Int64) {
        guard let p = player else { return }
        p.currentTime = TimeInterval(fromMs) / 1000
        p.play()
    }

    func audioPause() { player?.pause() }
}
