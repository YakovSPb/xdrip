package com.eveningoutpost.dexdrip.webservices;

import com.eveningoutpost.dexdrip.BestGlucose;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.CareLinkFollowRecentStore;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.Marker;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.RecentData;
import com.eveningoutpost.dexdrip.models.BgReading;
import com.eveningoutpost.dexdrip.models.UserError;
import com.eveningoutpost.dexdrip.utils.DexCollectionType;
import com.eveningoutpost.dexdrip.utilitymodels.NightscoutBatteryDevice;
import com.eveningoutpost.dexdrip.xdrip;

import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Компактный снимок для Nightscout/скриптов: текущая ГК + поля из последнего ответа CareLink
 * (без дополнительных запросов к CareLink — данные из {@link CareLinkFollowRecentStore}).
 */
public class WebServiceNightscoutCurrent extends BaseWebService {

    private static final String TAG = "WebServiceNSCurrent";

    @Override
    public WebResponse request(String query) {
        final BestGlucose.DisplayGlucose dg = BestGlucose.getDisplayGlucose();
        if (dg == null || BgReading.last() == null) {
            try {
                return new WebResponse(new JSONObject().put("error", "no glucose data").toString(),
                        404, "application/json");
            } catch (JSONException e) {
                return webError("no glucose data", 404);
            }
        }

        try {
            final JSONObject root = new JSONObject();
            root.put("value", round2(dg.unitized_value));
            final double deltaOut = dg.doMgDl ? dg.delta_mgdl : dg.delta_mgdl / 18.0;
            root.put("delta", round2(deltaOut));
            root.put("timestamp", isoUtcMillis(dg.timestamp));
            root.put("direction", dg.delta_name);

            if (DexCollectionType.getDexCollectionType() == DexCollectionType.CLFollow) {
                final String trend = simplifiedTrendFromCareLink(CareLinkFollowRecentStore.get());
                if (trend != null) {
                    root.put("trend", trend);
                }
                appendCareLink(root, CareLinkFollowRecentStore.get());
            }

            return new WebResponse(root.toString());
        } catch (JSONException e) {
            UserError.Log.wtf(TAG, e);
            return webError("json error", 500);
        }
    }

    private static double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private static float round1(float f) {
        return BigDecimal.valueOf(f).setScale(1, RoundingMode.HALF_UP).floatValue();
    }

    private static String isoUtcMillis(long millis) {
        final SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(new Date(millis)) + "Z";
    }

    private static String simplifiedTrendFromCareLink(RecentData rd) {
        if (rd == null || rd.lastSGTrend == null || rd.lastSGTrend.isEmpty()) {
            return null;
        }
        final String u = rd.lastSGTrend.toUpperCase(Locale.US);
        switch (u) {
            case "DOUBLE_UP":
            case "SINGLE_UP":
            case "UP":
            case "FORTYFIVE_UP":
                return "RISING";
            case "DOUBLE_DOWN":
            case "SINGLE_DOWN":
            case "DOWN":
            case "FORTYFIVE_DOWN":
                return "FALLING";
            case "NONE":
            case "NOT_COMPUTABLE":
            case "RATE_OUT_OF_RANGE":
                return "FLAT";
            default:
                return rd.lastSGTrend;
        }
    }

    private static void appendCareLink(JSONObject root, RecentData rd) throws JSONException {
        if (rd == null) {
            return;
        }
        final long age = CareLinkFollowRecentStore.getAgeMs();
        if (age >= 0) {
            root.put("carelinkDataAgeMs", age);
        }

        if (rd.activeInsulin != null && rd.activeInsulin.amount != null) {
            root.put("activeInsulin", round2(rd.activeInsulin.amount));
        }

        final int mCalib = minutesToNextCalib(rd);
        if (mCalib > 0) {
            root.put("timeToNextCalibration", formatHoursMinutesRu(mCalib));
        }

        final String calibTime = lastCalibrationHHmm(rd);
        if (calibTime != null) {
            root.put("lastCalibrationTime", calibTime);
        }

        final int mSens = minutesSensorLeft(rd);
        if (mSens > 0) {
            root.put("sensorTimeRemaining", formatSensorRemainingRu(mSens));
        }

        if (rd.reservoirRemainingUnits >= 0) {
            root.put("pumpReservoirUnits", round1(rd.reservoirRemainingUnits));
        }

        final int tx = rd.conduitBatteryLevel > 0 ? rd.conduitBatteryLevel : rd.gstBatteryLevel;
        if (tx > 0) {
            root.put("transmitterBattery", tx);
        }

        final int pumpPct = rd.pumpBatteryLevelPercent > 0
                ? rd.pumpBatteryLevelPercent
                : rd.medicalDeviceBatteryLevelPercent;
        if (pumpPct > 0) {
            root.put("pumpBattery", pumpPct);
        }

        try {
            final JSONObject up = NightscoutBatteryDevice.PHONE.getUploaderJson(xdrip.getAppContext());
            if (up != null && up.has("battery")) {
                final Object bat = up.get("battery");
                if (bat instanceof Number) {
                    root.put("phoneBattery", ((Number) bat).intValue());
                }
            }
        } catch (JSONException ignored) {
            // ignore
        }
    }

    private static int minutesToNextCalib(RecentData rd) {
        if (rd.timeToNextCalibrationMinutes > 0) {
            return rd.timeToNextCalibrationMinutes;
        }
        if (rd.timeToNextCalibHours > 0) {
            return rd.timeToNextCalibHours * 60;
        }
        return -1;
    }

    private static int minutesSensorLeft(RecentData rd) {
        if (rd.sensorDurationMinutes > 0) {
            return rd.sensorDurationMinutes;
        }
        if (rd.sensorDurationHours > 0) {
            return rd.sensorDurationHours * 60;
        }
        return -1;
    }

    private static String formatHoursMinutesRu(int totalMinutes) {
        if (totalMinutes <= 0) {
            return null;
        }
        final int h = totalMinutes / 60;
        final int m = totalMinutes % 60;
        final StringBuilder sb = new StringBuilder();
        if (h > 0) {
            sb.append(h).append(" ч ");
        }
        sb.append(m).append(" м");
        return sb.toString().trim();
    }

    private static String formatSensorRemainingRu(int totalMinutes) {
        if (totalMinutes <= 0) {
            return null;
        }
        final int d = totalMinutes / (24 * 60);
        final int rem = totalMinutes % (24 * 60);
        final int h = rem / 60;
        final int mi = rem % 60;
        final StringBuilder sb = new StringBuilder();
        if (d > 0) {
            sb.append(d).append(" сут ");
        }
        if (h > 0) {
            sb.append(h).append(" ч ");
        }
        if (mi > 0 || sb.length() == 0) {
            sb.append(mi).append(" м");
        }
        return sb.toString().trim();
    }

    private static String lastCalibrationHHmm(RecentData rd) {
        Date best = null;
        final List<Marker> markers = rd.markers;
        if (markers != null) {
            for (Marker m : markers) {
                if (m == null || m.type == null) {
                    continue;
                }
                if (!Marker.MARKER_TYPE_CALIBRATION.equals(m.type)) {
                    continue;
                }
                final Date d = m.getDate();
                if (d != null && (best == null || d.after(best))) {
                    best = d;
                }
            }
        }
        if (best == null) {
            return null;
        }
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.getDefault());
        return sdf.format(best);
    }
}
