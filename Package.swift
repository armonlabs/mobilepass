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
            url: "https://github.com/armonlabs/mobilepass/raw/v3.0.0-rc.1/ios/Distribution/MobilePassSDK.xcframework.3.0.0-rc.1.zip",
            checksum: "386082f99d1d74f7a4ed101a7fd2091cfb6bf6715e521bee8451805f63dfd4f6"),
    ]
)