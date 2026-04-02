package com.eveningoutpost.dexdrip.cgm.carelinkfollow.nightscout;

import android.content.Context;

import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.RecentData;
import com.eveningoutpost.dexdrip.models.JoH;
import com.eveningoutpost.dexdrip.models.UserError;
import com.eveningoutpost.dexdrip.utilitymodels.NightscoutUploader;
import com.eveningoutpost.dexdrip.utilitymodels.PersistentStore;
import com.eveningoutpost.dexdrip.utilitymodels.Pref;
import com.eveningoutpost.dexdrip.utils.CipherUtils;

import org.json.JSONObject;

/**
 * Отправка расширенного devicestatus (CareLink → Nightscout).
 */
public final class CareLinkNightscoutDeviceStatusUploader {

    private static final String TAG = "CL_NS_DS";
    private static final String PREF_LAST_HASH = "clfollow_ns_ds_body_hash";

    private CareLinkNightscoutDeviceStatusUploader() {
    }

    public static void maybeUpload(final RecentData recentData, final Context context) {
        if (!Pref.getBooleanDefaultFalse("cloud_storage_api_enable")) return;
        if (recentData == null || context == null) return;
        if (!JoH.pratelimit("clfollow-ns-ds-upload", 45)) return;

        try {
            final JSONObject doc = MedtronicDeviceStatusBuilder.build(context, recentData);
            if (doc == null) return;

            final String h = CipherUtils.getMD5(doc.toString());
            if (h.equals(PersistentStore.getString(PREF_LAST_HASH))) return;

            final NightscoutUploader uploader = new NightscoutUploader(context);
            if (uploader.uploadCareLinkMedtronicDeviceStatus(doc)) {
                PersistentStore.setString(PREF_LAST_HASH, h);
            }
        } catch (Exception e) {
            UserError.Log.e(TAG, "maybeUpload: " + e);
        }
    }
}

