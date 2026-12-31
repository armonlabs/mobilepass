# Armon MobilePass SDK

A headless SDK for secure access control via QR codes and Bluetooth Low Energy (BLE). Enables mobile apps to communicate with Armon-compatible access points for seamless entry.

## 🎯 SDK Focus

**MobilePass SDK** is a **headless library** that provides:

- ✅ QR code validation and processing
- ✅ Bluetooth Low Energy (BLE) communication with access points
- ✅ Remote access via server communication
- ✅ Automatic fallback between BLE and remote access
- ✅ State management and flow orchestration
- ✅ Location verification for remote access (when required)

**Your app controls:**

- 🎨 All UI/UX (camera, maps, dialogs, loading states)
- 📸 QR code scanning implementation
- 📍 Location services and verification

---

## ⚙️ Requirements

### Android

- **Min SDK:** 23 (Android 6.0)
- **Target SDK:** 34+
- **Permissions:**
  - `ACCESS_FINE_LOCATION` - For BLE scanning
  - `BLUETOOTH_SCAN` (Android 12+) - For BLE device discovery
  - `BLUETOOTH_CONNECT` (Android 12+) - For BLE communication

### iOS

- **Min iOS Version:** 15.0+
- **Swift:** 5.0+
- **Permissions:**
  - `NSBluetoothAlwaysUsageDescription` - For BLE communication

---

## 🚀 Installation

### Android

Add JitPack repository to your root `build.gradle`:

```gradle
allprojects {
    repositories {
        maven { url 'https://jitpack.io' }
    }
}
```

Add dependency to app-level `build.gradle`:

```gradle
dependencies {
    implementation 'com.github.armonlabs:mobilepass:v3.0.0-rc.1'
}
```

### iOS

Add Swift package dependency by using File > Swift Packages > Add Package Dependency

```
https://github.com/armonlabs/mobilepass.git
```

Choose "Exact Version" as the dependency rule and enter `3.0.0-rc.1`; Xcode does not pick a pre-release by itself.

Make sure that your target is selected

---

## 📖 Quick Start

### Android

```java
public class MainActivity extends AppCompatActivity implements MobilePassDelegate {

    private MobilePass sdk;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Configure SDK
        Configuration config = new Configuration();
        config.credentialProvider = credentialProvider; // See "Credential provider"
        config.memberId = "user123";
        config.serverUrl = "https://api.macfit.example";
        config.language = "en";
        config.connectionTimeout = 10;
        config.locationVerificationTimeout = 30;
        config.listener = this;
        config.logLevel = LogLevel.INFO;

        // Initialize
        sdk = new MobilePass(this, config);
    }

    // Process QR code when scanned
    public void onQRCodeScanned(String qrData) {
        QRCodeProcessResult result = sdk.processQRCode(qrData);

        if (result.isValid()) {
            Toast.makeText(this, "Processing...", Toast.LENGTH_SHORT).show();
        } else {
            handleError(result.getErrorType());
        }
    }

    // Implement MobilePassDelegate callbacks
    @Override
    public void onPassFlowStateChanged(PassFlowStateUpdate update) {
        // Handle state changes and completion
    }

    @Override
    public void onLocationVerificationRequired(LocationRequirement requirement) {
        // Show location verification UI if needed
    }

    @Override
    public void onPermissionRequired(int type) {
        // Request required permissions
    }

    // ... other delegate methods
}
```

### iOS

```swift
class ViewController: UIViewController, MobilePassDelegate {

    var sdk: MobilePass?

    override func viewDidLoad() {
        super.viewDidLoad()

        // Configure SDK
        let config = Configuration(
            memberId: "user123",
            serverUrl: "https://api.macfit.example",
            credentialProvider: credentialProvider, // See "Credential provider"
            barcode: nil,
            installationId: nil,
            language: "en",
            connectionTimeout: 10,
            locationVerificationTimeout: 30,
            continueWithoutBLE: false,
            logLevel: .info,
            delegate: self
        )

        // Initialize
        sdk = MobilePass(config: config)
    }

    // Process QR code when scanned
    func onQRCodeScanned(data: String) {
        let result = sdk?.processQRCode(data: data)

        if result?.isValid == true {
            showProgress("Processing...")
        } else {
            handleError(result?.errorType)
        }
    }

    // Implement MobilePassDelegate callbacks
    func onPassFlowStateChanged(state: PassFlowStateUpdate) {
        // Handle state changes and completion
    }

    func onLocationVerificationRequired(requirement: LocationRequirement) {
        // Show location verification UI if needed
    }

    func onPermissionRequired(type: NeedPermissionType) {
        // Request required permissions
    }

    // ... other delegate methods
}
```

> **Note:** See [API Reference](#-api-reference) section below for complete delegate callback implementations and detailed examples.

---

## 🔑 Credential provider

Every request to Mac+ carries the member token and a signature made with the device key that the app registered at login. The SDK does not hold that key and does not sign anything, it asks the app. There are two functions, because Mac+ expects the values in a different place on each channel:

| Function (Android / iOS) | Who calls Mac+ | The app returns |
| --- | --- | --- |
| `getHeaders` / `headers(for:)` | The phone: remote pass, list, analytics, public key | HTTP headers: `Authorization` (with `Bearer `), `X-Request-Id`, `X-Request-Time`, `X-Device-Key-Id`, `X-Signature` |
| `getBluetoothFields` / `bluetoothFields(for:)` | The device at the door | Body fields: `memberToken` (without `Bearer `), `requestId`, `requestTime`, `deviceKeyId`, `signature` |

Both get a `MobilePassRequest` with everything that is signed: `method`, `path`, `query` and `body`. The signed text is the same on both channels, lines are separated by a single `\n`:

```
{METHOD}\n{PATH}\n{TIMESTAMP}\n{REQUEST_ID}\n{BODY_HASH}
```

- `BODY_HASH` is the SHA-256 of `request.body` (UTF-8) in lowercase hex. Use `path` and `body` as they are given, do not build them again. On Bluetooth they are the ones of the request that the device will send.
- `TIMESTAMP` and `REQUEST_ID` are the values returned in the same answer.
- Mac+ has not confirmed yet what is signed for a `GET`: whether the query is included, and the hash of an empty body.
- The functions are called on the main thread, once for each request. Answer within 10 seconds, from any thread. Answer without an internet connection too, otherwise a Bluetooth pass cannot start.
- The request id must be a new UUID every time, a repeated one is refused.
- The SDK adds the values that it knows (SDK and app version, operating system, installation id, language header). If the app returns a value with the same name, the app's value is sent. `qrCodeId` always comes from the SDK.
- For a Bluetooth pass the fields are asked while the SDK is scanning. If the device turns out to be of the previous generation, they are not used. If the flow continues with the other method, the function of that channel is called.
- The SDK keeps a strong reference to the provider. Prefer a separate object over an Activity or a view controller.

### Android

```java
class CredentialProvider implements MobilePassCredentialProvider {

    @Override
    public void getHeaders(MobilePassRequest request, MobilePassCredentialCallback callback) {
        String id = UUID.randomUUID().toString();
        String time = utcNow(); // e.g. 2026-12-28T10:30:00Z

        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", "Bearer " + session.getToken());
        headers.put("X-Request-Id", id);
        headers.put("X-Request-Time", time);
        headers.put("X-Device-Key-Id", session.getDeviceKeyId());
        headers.put("X-Signature", sign(request, time, id));

        callback.onSuccess(headers); // or callback.onError(exception)
    }

    @Override
    public void getBluetoothFields(MobilePassRequest request, MobilePassCredentialCallback callback) {
        String id = UUID.randomUUID().toString();
        String time = utcNow();

        Map<String, String> fields = new HashMap<>();
        fields.put("memberToken", session.getToken());
        fields.put("requestId", id);
        fields.put("requestTime", time);
        fields.put("deviceKeyId", session.getDeviceKeyId());
        fields.put("signature", sign(request, time, id));

        callback.onSuccess(fields);
    }

    private String sign(MobilePassRequest request, String time, String id) {
        return session.sign(request.method + "\n" + request.path + "\n" + time + "\n" + id + "\n" + sha256Hex(request.body));
    }
}
```

### iOS

```swift
final class CredentialProvider: MobilePassCredentialProvider {
    func headers(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void) {
        let id = UUID().uuidString
        let time = utcNow() // e.g. 2026-12-28T10:30:00Z

        completion(.success([ // or completion(.failure(error))
            "Authorization": "Bearer \(session.token)",
            "X-Request-Id": id,
            "X-Request-Time": time,
            "X-Device-Key-Id": session.deviceKeyId,
            "X-Signature": sign(request, time: time, id: id)
        ]))
    }

    func bluetoothFields(for request: MobilePassRequest, completion: @escaping (Result<[String: String], Error>) -> Void) {
        let id = UUID().uuidString
        let time = utcNow()

        completion(.success([
            "memberToken": session.token,
            "requestId": id,
            "requestTime": time,
            "deviceKeyId": session.deviceKeyId,
            "signature": sign(request, time: time, id: id)
        ]))
    }

    private func sign(_ request: MobilePassRequest, time: String, id: String) -> String {
        return session.sign([request.method, request.path, time, id, sha256Hex(request.body)].joined(separator: "\n"))
    }
}
```

`session`, `utcNow` and `sha256Hex` stand for the app's own code.

---

## ⬆️ Upgrading from 2.x

- `apiKey` is removed and `credentialProvider` is required.
- `serverUrl` is the root address of Mac+.
- Minimum versions are iOS 15.0 and Android 6.0 (API 23).
- Start the SDK after the member has signed in and the device key is registered, and start it again when the member changes.
- `memberId` must be the MacFit number in the member token.
- On Android the SDK no longer accepts invalid server certificates. The old setting affected the whole app, so check your own test servers too.
- Handle the new results `7` and `8`.
- Keep giving `barcode` and `installationId`, devices of the previous generation need them.
- `message` of the result is empty except for devices of the previous generation. Choose the text in the app from `code` and the new `httpStatus`.
- The first launch after the update downloads the whole definition list again, which needs an internet connection.
- On iOS, when Bluetooth permission has never been asked and there is no other method, the flow now ends with `4` instead of staying open.

---

## 📚 API Reference

### Core Methods

#### `processQRCode(data: String)`

Process a scanned QR code and automatically start the pass flow.

**Returns:** `QRCodeProcessResult`

- `isValid: Bool` - Whether QR code is valid
- `errorType: QRCodeErrorType?` - Error type if invalid

**QRCodeErrorType Values:**

- `INVALID_FORMAT` (1) - Malformed QR data
- `NOT_FOUND` (2) - Not in authorized list
- `EXPIRED` (3) - QR code expired _(future use)_
- `UNAUTHORIZED` (4) - User not authorized _(future use)_

#### `sync()`

Synchronize authorized QR codes from server. Call on app launch or when refreshing access list.

#### `confirmLocationVerified()`

Confirm that location verification passed. Call after verifying user is within the required radius.

#### `cancelPassFlow()`

Cancel the current pass flow operation.

---

### Delegate Callbacks

#### `onPassFlowStateChanged(state: PassFlowStateUpdate)`

Called when pass flow state changes.

**PassFlowStateUpdate Types:**

- `stateChanged(state: Int, message: String?)` - Intermediate state
- `completed(result: PassFlowResult)` - Final result

**State Codes:**

```
Data States:
- 1101: DATA_INVALID_MEMBER_ID
    Member ID provided in configuration is invalid like zero

- 1201: DATA_QRCODE_LIST_INITIALIZING
    QR code list is being initialized for the first time; no cached data available yet

- 1202: DATA_QRCODE_LIST_SYNCING
    QR code list is actively syncing with the server to fetch the latest authorized codes

- 1203: DATA_QRCODE_LIST_USING_STORED_DATA
    Using previously cached QR code list; sync has not been performed yet in this session

- 1204: DATA_QRCODE_LIST_USING_STORED_DATA_AFTER_ERROR
    Sync failed; falling back to the last successfully cached QR code list

- 1205: DATA_QRCODE_LIST_USING_SYNCED_DATA
    Using freshly synced QR code list retrieved from the server


QR Code States:
- 1006: QRCODE_INVALID_FORMAT
- 1007: QRCODE_NO_MATCH
- 1008: QRCODE_FOUND
- 1009: QRCODE_CONTENT_INVALID

Action Tracking:
- 4102: PROCESS_ACTION_BLUETOOTH
- 4104: PROCESS_ACTION_REMOTE_ACCESS

Bluetooth States:
- 4202: RUN_ACTION_BLUETOOTH_OFF_WAITING
- 4206: RUN_ACTION_BLUETOOTH_CONNECTING
- 4205: RUN_ACTION_BLUETOOTH_TIMEOUT
- 4208: RUN_ACTION_BLUETOOTH_CONNECTION_FAILED
- 4209: RUN_ACTION_BLUETOOTH_PASS_SUCCEED
- 4210: RUN_ACTION_BLUETOOTH_RESULT_UNKNOWN

Location States:
- 4301: RUN_ACTION_LOCATION_WAITING
- 4302: RUN_ACTION_LOCATION_VALIDATED

Remote Access States:
- 4403: RUN_ACTION_REMOTE_ACCESS_UNAUTHORIZED
- 4404: RUN_ACTION_REMOTE_ACCESS_DEVICE_NOT_CONNECTED
- 4405: RUN_ACTION_REMOTE_ACCESS_DEVICE_TIMEOUT
- 4406: RUN_ACTION_REMOTE_ACCESS_NO_NETWORK
- 4407: RUN_ACTION_REMOTE_ACCESS_REQUEST_FAILED
- 4409: RUN_ACTION_REMOTE_ACCESS_PASS_SUCCEED
- 4410: RUN_ACTION_REMOTE_ACCESS_RESULT_UNKNOWN

Credential States:
- 4501: RUN_ACTION_CREDENTIALS_UNAVAILABLE
```

**PassFlowResult:**

- `result: Int` - Result code:
  - `1` - CANCEL: Flow cancelled by app
  - `2` - SUCCESS: Pass succeed
  - `3` - FAIL: General failure
  - `4` - FAIL_PERMISSION: Permission required (Bluetooth/Location)
  - `5` - FAIL_BLE_DISABLED: Bluetooth disabled
  - `6` - FAIL_LOCATION_TIMEOUT: Location verification timeout
  - `7` - FAIL_RESULT_UNKNOWN: The request was sent but no answer came back. **The door may have been opened**, do not tell the member that the pass failed
  - `8` - FAIL_CREDENTIALS_UNAVAILABLE: `credentialProvider` did not give usable values
- `direction: Int?` - Direction if available
- `clubId: String?` - Club ID if available
- `clubName: String?` - Club name if available
- `states: [PassFlowState]` - History of states
- `message: String?` - Displayable text, only from a Bluetooth device of the previous generation. Always `null` otherwise
- `code: String?` - Result code of the access attempt, e.g. `A-1001`, `A-3001`, `B-2`, `C-1019`
- `httpStatus: Int?` - HTTP status of the answer of Mac+ to the same attempt. `null` when Mac+ did not answer, or when a device decided on its own or is of the previous generation

**Result codes (`code`)**

Carried from the server on remote access and from the device on Bluetooth access - the same field either way, so the app never needs to know which channel completed the flow. It is independent of `result`: `result` reports how the SDK flow ended, `code` reports what the access attempt itself returned. This is what separates "daily limit reached", "card blocked", "door could not be opened" and "service temporarily unavailable", all of which arrive as `result: 3` today.

`null` is a valid value and not an error. It means no code was produced, because the flow never reached the server or the device (cancelled flow, missing permission, Bluetooth disabled, location timeout) or because it completed against a terminal whose firmware does not send result codes yet. That last case will be the common one for a while, since apps update faster than devices. Fall back to your own static texts whenever `code` is `null`.

Build your code table with a **default per prefix letter**, not per full code. Codes without a prefix (`INVALID_MEMBER`, `MERNIS_REQUIRED`...) come from Mac+ and need their own text or a general one:

```
A-1xxx  -> success
A-2xxx  -> access denied           -> own text
A-3xxx  -> door / terminal         -> "try again" or "try another gate"
A-4xxx  -> client / session        -> refresh session, retry once
A-5xxx  -> service communication   -> "try again shortly"
A-6xxx  -> configuration           -> direct the user to club staff
A-9999  -> unclassified            -> generic error + support
B-*     -> MultiSport rejection    -> own text for known codes, general text otherwise
C-*     -> FlyBy rejection         -> own text for known codes, general text otherwise
```

The code list is intentionally open ended: `B-` and `C-` codes are passed through from third party providers without being interpreted, so a code your table has never seen may arrive at any time. Fall back to the prefix default; never show an "unknown code" error. Do not derive the code from the HTTP status or the other way around - the same status can carry different codes, and `INVALID_MEMBER` over Bluetooth means a refused token with 400 and an unknown member with 200.

The status also depends on the channel. Over Bluetooth a rejected pass arrives with `200`, and `401` is about the integration token of the **device**, not about the member. Do not sign the member out because of it.

**When the other method is tried**

For `BluetoothThenRemote` and `RemoteThenBluetooth` codes, the second method is used only when the first request certainly was not processed: device not found, connection lost before the message was complete, no internet connection, no credentials, `A-4001` or HTTP 400 over Bluetooth (the token or the message was not accepted), or `A-5006` over Bluetooth (the device could not connect to Mac+ and sent nothing). `A-5005` is different: Mac+ gave no answer to the device but may have processed the pass. After a rejection, an unknown code or a missing answer the flow ends, so that a member is not charged for a second visit.

Two codes can be produced within a single pass when the QR code is configured as `BluetoothThenRemote` or `RemoteThenBluetooth`. The SDK reconciles them before reporting: a path that succeeded owns the result, otherwise the last path that produced a code wins. A path that produced no code never erases the code of an earlier one.

A few codes mean something slightly different depending on the channel. `A-4001` is "rejected by request validation" from the server and "member not found locally or challenge failed" from the device. `A-3002` never comes from the device, since a terminal that answered over Bluetooth is by definition reachable.

**Note on `message`:** even a device of the previous generation may send it empty or truncated while the code is always intact. This is why the code table has to live in the app.

#### `onLocationVerificationRequired(requirement: LocationRequirement)`

Called when remote access requires location verification.

**LocationRequirement:**

- `latitude: Double` - Target latitude
- `longitude: Double` - Target longitude
- `radius: Int` - Required radius in meters

**Action:** Show map UI and verify user is within radius, then call `sdk.confirmLocationVerified()`

#### `onPermissionRequired(type: NeedPermissionType)`

Called when SDK needs a permission or system capability to proceed with BLE access.

**NeedPermissionType Values:**

- `NEED_PERMISSION_BLUETOOTH` (1) - Bluetooth permission required (includes location on Android 11-)
- `NEED_ENABLE_BLE` (2) - Bluetooth needs to be enabled

**Behavior:**

- If `continueWithoutBLE = true` **and** there's a fallback action (e.g., remote access), the SDK will **skip** to the next action
- If `continueWithoutBLE = false` **or** there's no fallback action, the SDK will **wait** for the permission/capability
- For missing **permissions** (`NEED_PERMISSION_BLUETOOTH`), the app should request permission and retry the flow after granted
- For disabled **Bluetooth state** (`NEED_ENABLE_BLE`), the SDK will auto-retry when Bluetooth is enabled (if waiting)

**Note:** On Android 11 and below, location permission is required by the system for BLE scanning. The SDK automatically checks this and will notify with `NEED_PERMISSION_BLUETOOTH` if missing.

**Action:** Show appropriate permission dialog or settings prompt based on the type

#### `onQRCodesSyncStateChanged(state: QRCodesSyncState)`

Called when QR code sync state changes.

**QRCodesSyncState Values:**

- `syncStarted` - Sync started
- `syncCompleted(synced: Bool, count: Int)` - Sync finished
- `syncFailed(statusCode: Int)` - Sync failed with HTTP status
- `dataEmpty` - No QR codes available

#### `onMemberIdChanged()`

Called when member ID is updated.

#### `onSyncMemberIdCompleted(success: Bool, statusCode: Int?)`

Called when member ID sync completes.

#### `onLogReceived(log: LogItem)`

Called for SDK log messages (optional debugging).

The same messages are written to the system log in release builds too, starting from `logLevel`:

- **Android:** `adb logcat -s MobilePass`
- **iOS:** Console app, filter by subsystem `com.armongate.mobilepass`

They never contain the token, the signature, keys or member details. The `request` (request id) and `connection` values match the logs of Mac+ and of the device, please include them when reporting a problem.

---

## 🔧 Configuration Options

### Android Configuration

| Property                      | Type               | Required | Default | Description                                                    |
| ----------------------------- | ------------------ | -------- | ------- | -------------------------------------------------------------- |
| `credentialProvider`          | MobilePassCredentialProvider | ✅ Yes | - | Gives the member token and signature of each request |
| `memberId`                    | String             | ✅ Yes   | -       | User identifier                                                |
| `serverUrl`                   | String             | ✅ Yes   | -       | Mac+ root address                                              |
| `listener`                    | MobilePassDelegate | ✅ Yes   | -       | Callback handler                                               |
| `language`                    | String             | No       | `"en"`  | Language code (`"en"` or `"tr"`)                               |
| `barcode`                     | String             | No       | `null`  | Benefits Barcode ID, used by devices of the previous generation |
| `installationId`              | String             | No       | `null`  | Installation id of the app |
| `continueWithoutBLE`          | Boolean            | No       | `false` | Continue to next action if BLE unavailable (disabled/no perms) |
| `connectionTimeout`           | Integer            | No       | `10`    | BLE connection timeout in seconds                              |
| `locationVerificationTimeout` | Integer            | No       | `30`    | Location verification timeout in seconds                       |
| `logLevel`                    | LogLevel           | No       | `INFO`  | Log verbosity level                                            |

**Example:**

```java
Configuration config = new Configuration();
config.credentialProvider = credentialProvider; // See "Credential provider"
config.memberId = "user123";
config.serverUrl = "https://api.macfit.example";
config.language = "en";
config.continueWithoutBLE = false;
config.connectionTimeout = 10;
config.locationVerificationTimeout = 30;
config.listener = this;
config.logLevel = LogLevel.INFO;
```

### iOS Configuration

| Property                      | Type                | Required | Default | Description                                                    |
| ----------------------------- | ------------------- | -------- | ------- | -------------------------------------------------------------- |
| `credentialProvider`          | MobilePassCredentialProvider | ✅ Yes | - | Gives the member token and signature of each request |
| `memberId`                    | String              | ✅ Yes   | -       | User identifier                                                |
| `serverUrl`                   | String              | ✅ Yes   | -       | Mac+ root address                                              |
| `delegate`                    | MobilePassDelegate? | No       | `nil`   | Callback handler                                               |
| `language`                    | String?             | No       | `"en"`  | Language code (`"en"` or `"tr"`)                               |
| `barcode`                     | String?             | No       | `nil`   | Benefits Barcode ID, used by devices of the previous generation |
| `installationId`              | String?             | No       | `nil`   | Installation id of the app |
| `continueWithoutBLE`          | Bool?               | No       | `false` | Continue to next action if BLE unavailable (disabled/no perms) |
| `connectionTimeout`           | Int?                | No       | `10`    | BLE connection timeout in seconds                              |
| `locationVerificationTimeout` | Int?                | No       | `30`    | Location verification timeout in seconds                       |
| `logLevel`                    | LogLevel?           | No       | `.info` | Log verbosity level                                            |

**Example:**

```swift
let config = Configuration(
    memberId: "user123",
    serverUrl: "https://api.macfit.example",
    credentialProvider: credentialProvider, // See "Credential provider"
    barcode: nil,
    installationId: nil,
    language: "en",
    connectionTimeout: 10,
    locationVerificationTimeout: 30,
    continueWithoutBLE: false,
    logLevel: .info,
    delegate: self
)
```

---

## 📄 License

**⚠️ Commercial SDK Notice:**
This SDK is proprietary software intended for authorized commercial use only. Redistribution, sharing with third parties, or unauthorized use is strictly prohibited without explicit written permission from Armongate.

---

## 🆘 Support

For technical support, integration assistance, or feature requests:

- **SDK Related Technical Support:** mobile@armongate.com
- **Access Control System General Support:** support@armongate.com
