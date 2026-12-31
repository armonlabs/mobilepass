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
            url: "https://github.com/armonlabs/mobilepass/raw/v3.0.0-rc.2/ios/Distribution/MobilePassSDK.xcframework.3.0.0-rc.2.zip",
            checksum: "ad367e68807b5fbcd3e35e6e4fb9c5f0cceb0226376e39c7c9a566fa1dd37bf4"),
    ]
)