package com.armongate.mobilepasssdk.manager;

import android.content.Context;
import android.os.Build;

import com.armongate.mobilepasssdk.constant.ConfigurationDefaults;
import com.armongate.mobilepasssdk.constant.LogCodes;
import com.armongate.mobilepasssdk.constant.LogLevel;
import com.armongate.mobilepasssdk.constant.PassFlowStateCode;
import com.armongate.mobilepasssdk.constant.QRCodeListState;
import com.armongate.mobilepasssdk.constant.ServiceProviders;
import com.armongate.mobilepasssdk.constant.StorageKeys;
import com.armongate.mobilepasssdk.delegate.MobilePassCredentialProvider;
import com.armongate.mobilepasssdk.enums.Language;
import com.armongate.mobilepasssdk.flow.AppVersion;
import com.armongate.mobilepasssdk.model.Configuration;
import com.armongate.mobilepasssdk.model.CryptoKeyPair;
import com.armongate.mobilepasssdk.model.QRCodeContent;
import com.armongate.mobilepasssdk.model.QRCodeMatch;
import com.armongate.mobilepasssdk.model.RequestError;
import com.armongate.mobilepasssdk.model.StorageDataUserDetails;
import com.armongate.mobilepasssdk.model.request.RequestPagination;
import com.armongate.mobilepasssdk.model.request.RequestSetUserData;
import com.armongate.mobilepasssdk.model.response.ResponseAccessPointList;
import com.armongate.mobilepasssdk.model.response.ResponseAccessPointListItem;
import com.armongate.mobilepasssdk.model.response.ResponseAccessPointListQRCode;
import com.armongate.mobilepasssdk.service.BaseService;
import com.armongate.mobilepasssdk.service.DataService;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;

public class ConfigurationManager {

    private static ConfigurationManager instance = null;

    private static Context          mCurrentContext;
    private static Configuration    mCurrentConfig;
    private static CryptoKeyPair    mCurrentKeyPair;
    private static String           mCurrentServiceProvider;

    private static List<StorageDataUserDetails>                 mUserKeyDetails = new ArrayList<>();
    private static HashMap<String, QRCodeMatch>                 mQRCodes = new HashMap<>();
    private static HashMap<String, ResponseAccessPointListItem> mAccessPoints = new HashMap<>();
    private static List<ResponseAccessPointListItem>            mTempList = new ArrayList<>();

    private int                 mReceivedItemCount  = 0;
    private RequestPagination   mPagination         = null;
    private Long                mListSyncDate       = null;
    private boolean             mListClearFlag      = false;

    private ConfigurationManager() { }

    public static ConfigurationManager getInstance() {
        if (instance == null) {
            instance = new ConfigurationManager();
        }

        return instance;
    }

    public void setConfig(Context context, Configuration data) {
        // Note: Service provider detection removed (no longer needed without UI dependencies)
        mCurrentServiceProvider = "Unknown";
        mCurrentContext = context;
        mCurrentConfig = data;
    }

    public void setReady() {
        getStoredQRCodes();
        validateConfig();
        sendUserData();
    }

    public void setToken(String language) {
        if (mCurrentConfig != null) {
            mCurrentConfig.language = language;

            sendUserData();
        }
    }

    public QRCodeContent getQRCodeContent(String qrCodeData) {
        QRCodeMatch match = mQRCodes.get(qrCodeData);

        if (match != null) {
            ResponseAccessPointListItem details = mAccessPoints.get(match.accessPointId);

            if (details != null) {
                return new QRCodeContent(details.i, match.qrCode, details.t, details.g, details.c);
            }
        }

        return null;
    }

    public Context getCurrentContext() {
        return mCurrentContext;
    }

    public String getMemberId() {
        return mCurrentConfig != null ? mCurrentConfig.memberId : "";
    }

    public MobilePassCredentialProvider getCredentialProvider() {
        return mCurrentConfig != null ? mCurrentConfig.credentialProvider : null;
    }

    /** Version of the app that uses the SDK, null when it cannot be read */
    public String getAppVersion() {
        if (mCurrentContext == null) {
            return null;
        }

        try {
            return AppVersion.normalize(mCurrentContext.getPackageManager().getPackageInfo(mCurrentContext.getPackageName(), 0).versionName);
        } catch (Exception ex) {
            return null;
        }
    }

    public String getBarcodeId() { return mCurrentConfig != null ? mCurrentConfig.barcode : ""; }

    public String getInstallationId() { return mCurrentConfig != null ? mCurrentConfig.installationId : null; }

    public String getPrivateKey() {
        return mCurrentKeyPair != null ? mCurrentKeyPair.privateKey : "";
    }

    public String getServerURL() {
        String serverUrl = mCurrentConfig != null ? mCurrentConfig.serverUrl : "";

        // Paths of the requests begin with a slash
        while (serverUrl.endsWith("/")) {
            serverUrl = serverUrl.substring(0, serverUrl.length() - 1);
        }

        return serverUrl;
    }

    public String getLanguage() {
        // Normalized so that the accept-language header and the Bluetooth
        // language byte always resolve to the same language
        return Language.normalized(mCurrentConfig != null && mCurrentConfig.language != null ? mCurrentConfig.language : ConfigurationDefaults.Language).getValue();
    }

    public Integer getBLEConnectionTimeout() {
        return mCurrentConfig != null && mCurrentConfig.connectionTimeout != null ? mCurrentConfig.connectionTimeout : ConfigurationDefaults.BLEConnectionTimeout;
    }

    public Integer getLocationVerificationTimeout() {
        return mCurrentConfig != null && mCurrentConfig.locationVerificationTimeout != null ? mCurrentConfig.locationVerificationTimeout : ConfigurationDefaults.LocationVerificationTimeout;
    }

    public Boolean continueWithoutBLE() {
        return mCurrentConfig != null && mCurrentConfig.continueWithoutBLE != null ? mCurrentConfig.continueWithoutBLE : ConfigurationDefaults.ContinueWithoutBLE;
    }

    public int getLogLevel() {
        return mCurrentConfig != null && mCurrentConfig.logLevel != null ? mCurrentConfig.logLevel : LogLevel.INFO;
    }

    public int getQRCodesCount() {
        return mQRCodes.size();
    }

    public int getQRCodeListState() {
        switch (DelegateManager.getInstance().getQRCodeListState()) {
            case QRCodeListState.SYNCING:
                return PassFlowStateCode.DATA_QRCODE_LIST_SYNCING;
            case QRCodeListState.USING_STORED_DATA:
                return PassFlowStateCode.DATA_QRCODE_LIST_USING_STORED_DATA;
            case QRCodeListState.USING_STORED_DATA_AFTER_ERROR:
                return PassFlowStateCode.DATA_QRCODE_LIST_USING_STORED_DATA_AFTER_ERROR;
            case QRCodeListState.USING_SYNCED_DATA:
                return PassFlowStateCode.DATA_QRCODE_LIST_USING_SYNCED_DATA;
            default:
                return PassFlowStateCode.DATA_QRCODE_LIST_INITIALIZING;
        }
    }

    public boolean isMemberIdValid() {
        return !this.getMemberId().isEmpty() && !this.getMemberId().equals("0");
    }

    public void refreshList() {
        if (DelegateManager.getInstance().isQRCodeListRefreshable()) {
            LogManager.getInstance().info("QR Code definition list will be retrieved again with user request");
            this.getAccessPoints(true, false);
        }
    }

    private void getStoredQRCodes() {
        StorageManager.getInstance().deleteValue(mCurrentContext, StorageKeys.QRCODES);

        String[] storedList         = ListStorage.load(mCurrentContext);
        String storageQRCodes       = storedList != null ? storedList[0] : "";
        String storageAccessPoints  = storedList != null ? storedList[1] : "";

        Gson gson = new Gson();

        Type typeQRCodes        = new TypeToken<HashMap<String, QRCodeMatch>>(){}.getType();
        Type typeAccessPoints   = new TypeToken<HashMap<String, ResponseAccessPointListItem>>(){}.getType();

        mQRCodes        = gson.fromJson(storageQRCodes, typeQRCodes);
        mAccessPoints   = gson.fromJson(storageAccessPoints, typeAccessPoints);

        if (mQRCodes == null) {
            mQRCodes = new HashMap<>();
        }

        if (mAccessPoints == null) {
            mAccessPoints = new HashMap<>();
        }

        // Note: Stored data is loaded silently. Sync status is reported via onQRCodesSyncStateChanged()
        LogManager.getInstance().info("Stored QR Code list is ready to use, total: " + mQRCodes.size());
        LogManager.getInstance().info("Stored Access Point list is ready to use, total: " + mAccessPoints.size());
    }

    private void validateConfig() {
        if (mCurrentConfig == null) {
            String message = "Configuration is required for MobilePass";
            LogManager.getInstance().error(message, LogCodes.CONFIGURATION_VALIDATION);
            throw new Error(message);
        }

        if (mCurrentConfig.memberId == null || mCurrentConfig.memberId.isEmpty()) {
            String message = "Provide valid Member Id to continue, received data is empty!";
            LogManager.getInstance().error(message, LogCodes.CONFIGURATION_VALIDATION);
            throw new Error(message);
        }

        if (mCurrentConfig.serverUrl == null || mCurrentConfig.serverUrl.isEmpty()) {
            String message = "Provide valid Server URL to continue, received data is empty!";
            LogManager.getInstance().error(message, LogCodes.CONFIGURATION_VALIDATION);
            throw new Error(message);
        }

        if (mCurrentConfig.credentialProvider == null) {
            String message = "Provide credential provider to continue, requests cannot be signed without it!";
            LogManager.getInstance().error(message, LogCodes.CONFIGURATION_VALIDATION);
            throw new Error(message);
        }
    }

    private boolean checkKeyPair() {
        mCurrentKeyPair = null;

        String firstRun = StorageManager.getInstance().getValue(mCurrentContext, StorageKeys.FIRST_RUN);

        if (firstRun.isEmpty()) {
            LogManager.getInstance().info("First run of application");
            StorageManager.getInstance().setValue(mCurrentContext, StorageKeys.FIRST_RUN, "yes");
            StorageManager.getInstance().deleteValue(mCurrentContext, StorageKeys.USER_DETAILS);
        }

        String storedUserKeys = StorageManager.getInstance().getValue(mCurrentContext, StorageKeys.USER_DETAILS, new SecureAreaManager(mCurrentContext));

        if (!storedUserKeys.isEmpty() && SecureAreaManager.isPreviousFormat(StorageManager.getInstance().getValue(mCurrentContext, StorageKeys.USER_DETAILS))) {
            StorageManager.getInstance().setValue(mCurrentContext, StorageKeys.USER_DETAILS, storedUserKeys, new SecureAreaManager(mCurrentContext));
        }

        boolean newlyCreated = false;
        Gson gson = new Gson();

        if (storedUserKeys != null && !storedUserKeys.isEmpty()) {
            Type typeUserKeys = new TypeToken<List<StorageDataUserDetails>>(){}.getType();
            mUserKeyDetails = gson.fromJson(storedUserKeys, typeUserKeys);

            for (StorageDataUserDetails user : mUserKeyDetails) {
                if (user.userId.equals(getMemberId())) {
                    LogManager.getInstance().info("Key pair has already been generated for member");
                    mCurrentKeyPair = new CryptoKeyPair(user.publicKey, user.privateKey);
                    break;
                }
            }
        }

        if (mCurrentKeyPair == null) {
            mCurrentKeyPair = CryptoManager.getInstance().generateKeyPair();
            LogManager.getInstance().info("New key pair is generated for member");
            
            mUserKeyDetails.add(new StorageDataUserDetails(getMemberId(), mCurrentKeyPair.publicKey, mCurrentKeyPair.privateKey));

            StorageManager.getInstance().setValue(mCurrentContext, StorageKeys.USER_DETAILS, gson.toJson(mUserKeyDetails), new SecureAreaManager(mCurrentContext));

            newlyCreated = true;
        }

        return newlyCreated;
    }

    private void sendUserData() {
        if (mCurrentContext != null) {
            boolean needUpdate = checkKeyPair();

            String storedMemberId = StorageManager.getInstance().getValue(mCurrentContext, StorageKeys.MEMBERID);

            if (storedMemberId == null || storedMemberId.isEmpty() || !storedMemberId.equals(getMemberId())) {
                DelegateManager.getInstance().onMemberIdChanged();
                needUpdate = true;
            }

            if (needUpdate) {
                RequestSetUserData request = new RequestSetUserData();
                request.clubMemberId = getMemberId();
                request.publicKey = mCurrentKeyPair.getPublicKeyWithoutHead();

                new DataService().sendUserInfo(request, new BaseService.ServiceResultListener<Object>() {
                    @Override
                    public void onCompleted(Object response) {
                        StorageManager.getInstance().setValue(mCurrentContext, StorageKeys.MEMBERID, getMemberId());

                        DelegateManager.getInstance().onMemberIdSyncCompleted(true, null);
                        LogManager.getInstance().info("User info has been shared with server successfully and member id is ready now");

                        getAccessPoints(false, false);
                    }

                    @Override
                    public void onError(RequestError error) {
                        int statusCode = error.httpStatus;

                        DelegateManager.getInstance().onMemberIdSyncCompleted(false, statusCode);
                        LogManager.getInstance().error("Sending user info to server has failed with status code " + statusCode, LogCodes.CONFIGURATION_SERVER_SYNC_INFO);

                        getAccessPoints(false, false);
                    }
                });
            } else {
                LogManager.getInstance().info("User info has already been sent to server for member");
                getAccessPoints(false, false);
            }
        }
    }

    private void processQRCodesResponse(ResponseAccessPointList response) {
        if (response == null) {
            LogManager.getInstance().error("Empty data received for access points list", LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
            onListFailed(0);
            return;
        }

        if (response.i == null || response.p == null) {
            LogManager.getInstance().error("Synchronization list response has invalid fields", LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
            onListFailed(0);
            return;
        }

        mReceivedItemCount += response.i.length;

        mTempList.addAll(Arrays.asList(response.i));
        // Open to show received access point definitions with for loop
        // LogManager.getInstance().debug(new Gson().toJson(item));

        if (response.p.c > mReceivedItemCount) {
            mPagination.s = mReceivedItemCount;
            fetchAccessPoints();
        } else {
            if (mListClearFlag) {
                mQRCodes = new HashMap<>();
                mAccessPoints = new HashMap<>();

                LogManager.getInstance().info("Stored qr code and access points lists are cleared");
            }

            LogManager.getInstance().info("Total " + mTempList.size() + " item(s) received from server for definition list of access points");

            for (ResponseAccessPointListItem item :
                    mTempList) {
                if (item.i != null && !item.i.isEmpty()) {
                    ResponseAccessPointListItem storedAccessPoint = mAccessPoints.get(item.i);

                    List<String> storedQRCodeData = storedAccessPoint != null ? new ArrayList<>(Arrays.asList(storedAccessPoint.d)) : new ArrayList<String>();
                    List<String> newQrCodeData = new ArrayList<>();

                    if (item.q != null) {
                        for (ResponseAccessPointListQRCode qrCode :
                                item.q) {
                            if (qrCode.q != null && !qrCode.q.isEmpty()) {
                                storedQRCodeData.remove(qrCode.q);
                                newQrCodeData.add(qrCode.q);

                                mQRCodes.put(qrCode.q, new QRCodeMatch(item.i, qrCode));
                            } else {
                                LogManager.getInstance().warn("QR code data is empty that received in synchronization for access point id " + item.i, LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
                            }
                        }
                    } else {
                        LogManager.getInstance().warn("QR code list received empty while synchronization for access point id " + item.i, LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
                    }

                    for (String qrCodeData :
                            storedQRCodeData) {
                        LogManager.getInstance().info(qrCodeData + " is removed from definitions");
                        mQRCodes.remove(qrCodeData);
                    }

                    item.q = new ResponseAccessPointListQRCode[0];
                    item.d = newQrCodeData.toArray(new String[0]);

                    mAccessPoints.put(item.i, item);
                } else {
                    LogManager.getInstance().warn("Updated or added item received from server but id is empty!", LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
                }
            }

            String valueQRCodesToStore      = new Gson().toJson(mQRCodes);
            String valueAccessPointsToStore = new Gson().toJson(mAccessPoints);

            ListStorage.save(mCurrentContext, valueQRCodesToStore, valueAccessPointsToStore, new Date().getTime());

            LogManager.getInstance().info("Updated QR Code list is ready to use, total: " + mQRCodes.size() + ", version: " + ConfigurationDefaults.CurrentListVersion);
            LogManager.getInstance().info("Updated Access Point list is ready to use, total: " + mAccessPoints.size() + ", version: " + ConfigurationDefaults.CurrentListVersion);

            if (!mQRCodes.isEmpty()) {
                LogManager.getInstance().info("Up to date qr code list will be used for passing flow");
            } else {
                LogManager.getInstance().warn("There is no qr code that retrieved from server to continue passing flow", LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
            }

            DelegateManager.getInstance().onQRCodeListStateChanged(QRCodeListState.USING_SYNCED_DATA, mQRCodes.size());

            clearConfigActiveDate();
        }
    }

    private void fetchAccessPoints() {
        new DataService().getAccessList(mPagination, mListSyncDate, new BaseService.ServiceResultListener<ResponseAccessPointList>() {
            @Override
            public void onCompleted(ResponseAccessPointList response) {
                processQRCodesResponse(response);
            }

            @Override
            public void onError(RequestError error) {
                if (error.httpStatus == 409) {
                    clearConfigActiveDate();

                    LogManager.getInstance().warn("Sync error received for qr codes and access points, definition list will be retrieved again", LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
                    getAccessPoints(true, true);
                } else {
                    onListFailed(error.httpStatus);
                }
            }
        });
    }

    private void onListFailed(int statusCode) {
        clearConfigActiveDate();

        DelegateManager.getInstance().onQRCodesSyncFailed(statusCode);

        LogManager.getInstance().error("Getting definition list of qr codes and access points has failed with status code " + statusCode, LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
        LogManager.getInstance().warn(!mQRCodes.isEmpty() ? "Stored qr code list will be used for passing flow" : "There is no qr code that stored before to continue passing flow", LogCodes.CONFIGURATION_SERVER_SYNC_LIST);
        DelegateManager.getInstance().onQRCodeListStateChanged(QRCodeListState.USING_STORED_DATA_AFTER_ERROR, mQRCodes.size());
    }

    private void clearConfigActiveDate() {
        StorageManager.getInstance().deleteValue(mCurrentContext, StorageKeys.FLAG_CONFIGURATION_ACTIVE);
    }

    private boolean isGetAccessPointsAvailable() {
        String storedConfigActiveDate = StorageManager.getInstance().getValue(mCurrentContext, StorageKeys.FLAG_CONFIGURATION_ACTIVE);
        Long lastActiveDate = null;

        if (storedConfigActiveDate != null && !storedConfigActiveDate.isEmpty()) {
            try {
                lastActiveDate = Long.parseLong(storedConfigActiveDate);
            } catch (Exception ex) {
                LogManager.getInstance().info("Found invalid configuration activation date at storage: " + storedConfigActiveDate);
            }
        }

        return lastActiveDate == null || (Math.abs(new Date().getTime() - lastActiveDate) > 3000);
    }

    private void getAccessPoints(boolean clear, boolean force) {
        if (isGetAccessPointsAvailable() || force) {
            StorageManager.getInstance().setValue(mCurrentContext, StorageKeys.FLAG_CONFIGURATION_ACTIVE, new Date().getTime() + "");

            LogManager.getInstance().info("Syncing definition list with server has been started");
            DelegateManager.getInstance().onQRCodeListStateChanged(QRCodeListState.SYNCING, mQRCodes.size());

            boolean forceFlag = force;

            String storedListVersion = StorageManager.getInstance().getValue(mCurrentContext, StorageKeys.LIST_VERSION);

            if (storedListVersion == null || !storedListVersion.equals(ConfigurationDefaults.CurrentListVersion)) {
                LogManager.getInstance().info("Force to clear definition list before fetch because of difference on version");
                forceFlag = true;
            }

            mListClearFlag = clear || forceFlag;

            if (mListClearFlag) {
                mListSyncDate = null;
            } else {
                String storedSyncDate = StorageManager.getInstance().getValue(mCurrentContext, StorageKeys.LIST_SYNC_DATE);

                if (storedSyncDate != null && !storedSyncDate.isEmpty()) {
                    try {
                        mListSyncDate = Long.parseLong(storedSyncDate);
                    } catch (Exception ex) {
                        LogManager.getInstance().info("Found invalid sync date at storage: " + storedSyncDate);
                    }
                }
            }

            mPagination = new RequestPagination();
            mPagination.t = 100;
            mPagination.s = 0;

            mReceivedItemCount = 0;
            mTempList = new ArrayList<>();

            this.fetchAccessPoints();
        } else {
            LogManager.getInstance().info("Get access list from server is cancelled because of another active progress");
        }
    }
}
