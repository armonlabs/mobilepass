package com.armongate.mobilepasssdk.manager;

import android.content.Context;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.constant.ConfigurationDefaults;
import com.armongate.mobilepasssdk.constant.LogCodes;
import com.armongate.mobilepasssdk.constant.StorageKeys;
import com.armongate.mobilepasssdk.protocol.ListSeal;

import java.security.SecureRandom;

/**
 * Stores the definition list together with a seal.
 *
 * Public keys of the devices are read only from this list, so a list that was
 * changed on the phone must not be used. It is deleted and downloaded again.
 */
final class ListStorage {

    private ListStorage() { }

    /** QR codes and access points, null when there is no trustworthy list */
    static @Nullable String[] load(Context context) {
        StorageManager storage = StorageManager.getInstance();

        String qrCodes      = storage.getValue(context, StorageKeys.LIST_QRCODES);
        String accessPoints = storage.getValue(context, StorageKeys.LIST_ACCESSPOINTS);

        if (qrCodes.isEmpty() && accessPoints.isEmpty()) {
            return null;
        }

        String keyBase64    = storage.getValue(context, StorageKeys.LIST_SEAL_KEY, new SecureAreaManager(context));
        String seal         = storage.getValue(context, StorageKeys.LIST_SEAL);

        if (!keyBase64.isEmpty() && ListSeal.isValid(Base64.decode(keyBase64, Base64.NO_WRAP), qrCodes, accessPoints, seal)) {
            return new String[] { qrCodes, accessPoints };
        }

        LogManager.getInstance().warn("Stored definition list cannot be verified, it will be retrieved again", LogCodes.CONFIGURATION_STORAGE);

        storage.deleteValue(context, StorageKeys.LIST_QRCODES);
        storage.deleteValue(context, StorageKeys.LIST_ACCESSPOINTS);
        storage.deleteValue(context, StorageKeys.LIST_SEAL);
        storage.deleteValue(context, StorageKeys.LIST_SYNC_DATE);
        // Missing version forces a complete synchronization
        storage.deleteValue(context, StorageKeys.LIST_VERSION);
        return null;
    }

    static void save(Context context, String qrCodes, String accessPoints, long syncDate) {
        StorageManager storage = StorageManager.getInstance();

        String keyBase64 = storage.getValue(context, StorageKeys.LIST_SEAL_KEY, new SecureAreaManager(context));

        if (keyBase64.isEmpty()) {
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            keyBase64 = Base64.encodeToString(key, Base64.NO_WRAP);

            if (!storage.setValue(context, StorageKeys.LIST_SEAL_KEY, keyBase64, new SecureAreaManager(context))) {
                // List is still used in this session, but it is not kept without a seal
                LogManager.getInstance().warn("Definition list is not stored, seal key is not available", LogCodes.CONFIGURATION_STORAGE);
                return;
            }
        }

        storage.setValue(context, StorageKeys.LIST_QRCODES, qrCodes);
        storage.setValue(context, StorageKeys.LIST_ACCESSPOINTS, accessPoints);
        storage.setValue(context, StorageKeys.LIST_SEAL, ListSeal.create(Base64.decode(keyBase64, Base64.NO_WRAP), qrCodes, accessPoints));
        storage.setValue(context, StorageKeys.LIST_VERSION, ConfigurationDefaults.CurrentListVersion);
        storage.setValue(context, StorageKeys.LIST_SYNC_DATE, String.valueOf(syncDate));
    }
}
