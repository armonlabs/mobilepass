// swift-tools-version:5.5
import PackageDescription
let package = Package(
    name: "MobilePassSDK",
	platforms: [
        .iOS(.v15)
    ],
    products: [
        .library(
            name: "MobilePassSDK",
            targets: ["MobilePassSDK"]),
    ],
    targets: [
        .binaryTarget(
            name: "MobilePassSDK",
            url: "https://github.com/armonlabs/mobilepass/raw/v3.0.0-rc.3/ios/Distribution/MobilePassSDK.xcframework.3.0.0-rc.3.zip",
            checksum: "905095ed90412a1a0bec20f8d5cbe895d7ebb0931318b7693f363b3375dd0888"),
    ]
)