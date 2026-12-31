package com.armongate.mobilepasssdk.model;

import androidx.annotation.Nullable;

import com.armongate.mobilepasssdk.constant.ConfigurationDefaults;
import com.armongate.mobilepasssdk.delegate.MobilePassCredentialProvider;
import com.armongate.mobilepasssdk.delegate.MobilePassDelegate;

public class Configuration {

    /**
     * Provides the member token and signature of each request.
     *
     * The SDK keeps a strong reference, prefer an object that does not hold an Activity.
     */
    public MobilePassCredentialProvider credentialProvider;

    /**
     * Member id that will be used for validation to pass
     */
    public String memberId;

    /**
     * Barcode id that received with Benefits System
     */
    public @Nullable String barcode;

    /**
     * Application installation id for identifying unique installation
     */
    public @Nullable String installationId;

    /**
     * Root address of the Mac+ API, e.g. https://api.macfit.com
     */
    public String serverUrl;

    /**
     * Language code to localize texts
     *
     * 'tr' - Turkish
     * 'en' - English
     */
    public @Nullable String language;

    /**
     * Bluetooth connection timeout in seconds
     *
     * default: 10 seconds
     */
    public @Nullable Integer connectionTimeout;

    /**
     * Location verification timeout in seconds (for remote access with location requirement)
     *
     * default: 30 seconds
     */
    public @Nullable Integer locationVerificationTimeout;

    /**
     * Flag to decide action when BLE is unavailable (disabled, missing permissions, etc.)
     *
     * "true" means continue to next action (e.g., remote access) if BLE requirements not met
     * "false" means wait for user to satisfy BLE requirements
     *
     * default: false
     */
    public @Nullable Boolean continueWithoutBLE;

    /**
     * Minimum level to be informed about logs
     *
     * default: LogLevel.INFO (2)
     */
    public @Nullable Integer logLevel;

    /**
     * Optional listener instance for MobilePass SDK callbacks
     */
    public @Nullable MobilePassDelegate listener;


    public String getLog() {
        // Member details are not written to the logs
        return "ServerUrl: " + this.serverUrl
                + " | MemberId: " + (this.memberId != null && !this.memberId.isEmpty() ? "Set" : "Empty")
                + " | Barcode: " + (this.barcode != null && !this.barcode.isEmpty() ? "Set" : "Empty")
                + " | InstallationId: " + (this.installationId != null && !this.installationId.isEmpty() ? "Set" : "Empty")
                + " | CredentialProvider: " + (this.credentialProvider != null ? "Set" : "Empty")
                + " | ContinueWithoutBLE: " + (this.continueWithoutBLE != null ? this.continueWithoutBLE : ConfigurationDefaults.ContinueWithoutBLE)
                + " | BLEConnectionTimeout: " + (this.connectionTimeout != null ? this.connectionTimeout : ConfigurationDefaults.BLEConnectionTimeout);
    }

}
