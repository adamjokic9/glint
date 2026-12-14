// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Glint",
    platforms: [.macOS(.v14)],
    dependencies: [
        // libmpv + FFmpeg (LGPL build), linked statically.
        .package(url: "https://github.com/mpvkit/MPVKit.git", exact: "1.1.1"),
    ],
    targets: [
        .executableTarget(
            name: "Glint",
            dependencies: [.product(name: "MPVKit", package: "MPVKit")],
            path: "Sources/Glint"
        )
    ]
)
