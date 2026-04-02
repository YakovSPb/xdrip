package com.eveningoutpost.dexdrip.cgm.carelinkfollow.nightscout;

import android.content.Context;

import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.Basal;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.ClearedNotification;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.Marker;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.NotificationHistory;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.PumpBannerState;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.RecentData;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.TextMap;
import com.eveningoutpost.dexdrip.models.DateUtil;
import com.eveningoutpost.dexdrip.models.JoH;
import com.eveningoutpost.dexdrip.utilitymodels.NightscoutBatteryDevice;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Сборка devicestatus для Nightscout из CareLink RecentData.
 *
 * Формат совместим с Nightscout status.json: pump.reservoir и pump.battery.percent.
 * Дополнительные поля кладутся в pump.extended (и опционально в notes).
 */
public final class MedtronicDeviceStatusBuilder {

    private static final String DEVICE_LABEL = "xDrip+ CareLink";

    private MedtronicDeviceStatusBuilder() {
    }

    private static String formatHoursMinutesRu(final int totalMinutes) {
        if (totalMinutes <= 0) return null;
        final int h = totalMinutes / 60;
        final int m = totalMinutes % 60;
        final StringBuilder sb = new StringBuilder();
        if (h > 0) sb.append(h).append(" ч ");
        sb.append(m).append(" м");
        return sb.toString().trim();
    }

    private static String formatSensorRemainingRu(final int totalMinutes) {
        if (totalMinutes <= 0) return null;
        final int d = totalMinutes / (24 * 60);
        final int rem = totalMinutes % (24 * 60);
        final int h = rem / 60;
        final int m = rem % 60;
        final StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(d).append(" сут ");
        if (h > 0) sb.append(h).append(" ч ");
        if (m > 0 || sb.length() == 0) sb.append(m).append(" м");
        return sb.toString().trim();
    }

    private static int minutesToNextCalib(final RecentData rd) {
        if (rd == null) return -1;
        if (rd.timeToNextCalibrationMinutes > 0) return rd.timeToNextCalibrationMinutes;
        if (rd.timeToNextCalibHours > 0) return rd.timeToNextCalibHours * 60;
        return -1;
    }

    private static int minutesSensorLeft(final RecentData rd) {
        if (rd == null) return -1;
        if (rd.sensorDurationMinutes > 0) return rd.sensorDurationMinutes;
        if (rd.sensorDurationHours > 0) return rd.sensorDurationHours * 60;
        return -1;
    }

    private static String lastCalibrationHHmm(final RecentData rd) {
        if (rd == null) return null;
        Date best = null;
        final List<Marker> markers = rd.markers;
        if (markers != null) {
            for (Marker m : markers) {
                if (m == null || m.type == null) continue;
                if (!Marker.MARKER_TYPE_CALIBRATION.equals(m.type)) continue;
                final Date d = m.getDate();
                if (d != null && (best == null || d.after(best))) best = d;
            }
        }
        if (best == null) return null;
        final SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.getDefault());
        return sdf.format(best);
    }

    private static String buildNotes(final JSONObject ext) {
        if (ext == null || ext.length() == 0) return null;
        final StringBuilder sb = new StringBuilder();
        appendLine(sb, "Время до калибровки", ext.optString("Время до калибровки", null));
        appendLine(sb, "Время калибровки", ext.optString("Время калибровки", null));
        appendLine(sb, "Сенсору осталось", ext.optString("Сенсору осталось", null));
        appendLine(sb, "Остаток в помпе", ext.optString("Остаток в помпе", null));
        appendLine(sb, "Заряд транса", ext.has("Заряд транса") ? String.valueOf(ext.opt("Заряд транса")) : null);
        appendLine(sb, "Заряд помпы", ext.has("Заряд помпы") ? String.valueOf(ext.opt("Заряд помпы")) : null);
        return sb.toString().trim();
    }

    private static void appendLine(final StringBuilder sb, final String k, final String v) {
        if (v == null || v.isEmpty()) return;
        if (sb.length() > 0) sb.append("\n");
        sb.append(k).append(": ").append(v);
    }

    private static String formatDdHhMmRu(final long totalMinutes) {
        if (totalMinutes <= 0) return null;
        final long d = totalMinutes / (24 * 60);
        final long rem = totalMinutes % (24 * 60);
        final long h = rem / 60;
        final long m = rem % 60;
        final StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(d).append(" сут ");
        if (h > 0) sb.append(h).append(" ч ");
        if (m > 0 || sb.length() == 0) sb.append(m).append(" м");
        return sb.toString().trim();
    }

    private static ClearedNotification latestCleared(final RecentData rd, final String... messageIds) {
        if (rd == null || rd.notificationHistory == null || rd.notificationHistory.clearedNotifications == null) {
            return null;
        }
        ClearedNotification best = null;
        for (final ClearedNotification n : rd.notificationHistory.clearedNotifications) {
            if (n == null) continue;
            final String id = n.getMessageId();
            if (id == null) continue;
            boolean match = false;
            for (final String m : messageIds) {
                if (m != null && m.equals(id)) {
                    match = true;
                    break;
                }
            }
            if (!match) continue;
            final Date dt = (n.triggeredDateTime != null) ? n.triggeredDateTime : n.dateTime;
            if (dt == null) continue;
            if (best == null) {
                best = n;
            } else {
                final Date bestDt = (best.triggeredDateTime != null) ? best.triggeredDateTime : best.dateTime;
                if (bestDt == null || dt.after(bestDt)) {
                    best = n;
                }
            }
        }
        return best;
    }

    public static JSONObject buildExtended(final RecentData rd) throws JSONException {
        if (rd == null) return null;

        final JSONObject ext = new JSONObject();

        // calibration
        final String calibRem = formatHoursMinutesRu(minutesToNextCalib(rd));
        if (calibRem != null) {
            ext.put("Время до калибровки", calibRem);
            ext.put("hoursToCalibration", calibRem);
        }
        final String calibTime = lastCalibrationHHmm(rd);
        if (calibTime != null) {
            ext.put("Время калибровки", calibTime);
            ext.put("lastCalibration", calibTime);
        }

        // sensor time left
        final String sensLeft = formatSensorRemainingRu(minutesSensorLeft(rd));
        if (sensLeft != null) {
            ext.put("Сенсору осталось", sensLeft);
            ext.put("sensorTimeLeft", sensLeft);
        }

        // reservoir
        if (rd.reservoirRemainingUnits >= 0) {
            ext.put("Остаток в помпе", JoH.qs(rd.reservoirRemainingUnits, 1));
        }

        // transmitter / conduit
        final int tx = rd.conduitBatteryLevel > 0 ? rd.conduitBatteryLevel : rd.gstBatteryLevel;
        if (tx > 0) {
            ext.put("Заряд транса", tx);
            ext.put("transmitterBattery", tx);
        }

        // pump battery
        final int pumpPct = rd.pumpBatteryLevelPercent > 0 ? rd.pumpBatteryLevelPercent : rd.medicalDeviceBatteryLevelPercent;
        if (pumpPct > 0) {
            ext.put("Заряд помпы", pumpPct);
            ext.put("pumpBatteryPercent", pumpPct);
        }

        // TIR / above / below
        if (rd.timeInRange > 0 || rd.aboveHyperLimit > 0 || rd.belowHypoLimit > 0) {
            final String tir = String.valueOf(Math.max(rd.timeInRange, 0));
            final String above = String.valueOf(Math.max(rd.aboveHyperLimit, 0));
            final String below = String.valueOf(Math.max(rd.belowHypoLimit, 0));
            ext.put("Норм/выше/ниже", tir + "/" + above + "/" + below);
            ext.put("timeInRange", rd.timeInRange);
            ext.put("timeAboveRange", rd.aboveHyperLimit);
            ext.put("timeBelowRange", rd.belowHypoLimit);
        }

        // active insulin
        if (rd.activeInsulin != null && rd.activeInsulin.amount != null) {
            ext.put("Активный инсулин", JoH.qs(rd.activeInsulin.amount, 2));
            ext.put("activeInsulin", rd.activeInsulin.amount);
        }

        // infusion set / reservoir change markers (best effort from notifications)
        final ClearedNotification setChange = latestCleared(rd, "N109");
        if (setChange != null) {
            final Date dt = (setChange.triggeredDateTime != null) ? setChange.triggeredDateTime : setChange.dateTime;
            if (dt != null) {
                final SimpleDateFormat sdf = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
                ext.put("Смена канюли", sdf.format(dt));
                ext.put("infusionSetChange", DateUtil.toISOString(dt.getTime()));
            }
            final String msg = TextMap.getNotificationMessage(rd.getDeviceFamily(), setChange);
            if (msg != null) {
                ext.put("infusionSetMessage", msg);
            }
        }

        final ClearedNotification reservoirChange = latestCleared(rd, "N105", "N113", "N066", "N069", "N130");
        if (reservoirChange != null) {
            final Date dt = (reservoirChange.triggeredDateTime != null) ? reservoirChange.triggeredDateTime : reservoirChange.dateTime;
            if (dt != null) {
                final SimpleDateFormat sdf = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
                ext.put("Смена резервуара", sdf.format(dt));
                ext.put("reservoirChange", DateUtil.toISOString(dt.getTime()));
            }
            final String msg = TextMap.getNotificationMessage(rd.getDeviceFamily(), reservoirChange);
            if (msg != null) {
                ext.put("reservoirMessage", msg);
            }
        }

        // "load reservoir" banner state (during change)
        final List<PumpBannerState> pbs = rd.pumpBannerState;
        if (pbs != null) {
            for (final PumpBannerState s : pbs) {
                if (s == null || s.type == null) continue;
                if (!PumpBannerState.STATE_LOAD_RESERVOIR.equals(s.type)) continue;
                if (s.timeRemaining > 0) {
                    final String left = formatDdHhMmRu(s.timeRemaining);
                    if (left != null) {
                        ext.put("Загрузка резервуара", left);
                        ext.put("loadReservoirRemaining", s.timeRemaining);
                    }
                } else {
                    ext.put("Загрузка резервуара", "активно");
                }
                break;
            }
        }

        // updated (server-side timestamps if present)
        final long upd = rd.lastMedicalDeviceDataUpdateServerTime > 0 ? rd.lastMedicalDeviceDataUpdateServerTime : rd.lastConduitUpdateServerTime;
        if (upd > 0) {
            ext.put("Обновлено", DateUtil.toISOString(upd));
            ext.put("updated", DateUtil.toISOString(upd));
        }

        return ext.length() > 0 ? ext : null;
    }

    public static JSONObject build(final Context ctx, final RecentData rd) throws JSONException {
        if (rd == null) return null;

        final JSONObject root = new JSONObject();
        root.put("device", DEVICE_LABEL);
        root.put("created_at", DateUtil.toNightscoutFormat(JoH.tsl()));

        // uploader (PHONE battery)
        if (ctx != null) {
            final JSONObject uploader = NightscoutBatteryDevice.PHONE.getUploaderJson(ctx);
            if (uploader != null) {
                root.put("uploader", uploader);
            }
        }

        final JSONObject builtExt = buildExtended(rd);
        final JSONObject ext = builtExt != null ? builtExt : new JSONObject();
        final int pumpPct = rd.pumpBatteryLevelPercent > 0 ? rd.pumpBatteryLevelPercent : rd.medicalDeviceBatteryLevelPercent;

        // basal
        final Basal basal = rd.basal;
        if (basal != null) {
            if (basal.basalRate != null && basal.basalRate > 0) {
                ext.put("База", JoH.qs(basal.basalRate, 2) + " U/h");
                ext.put("basalRate", basal.basalRate);
            }
            if (basal.activeBasalPattern != null && !basal.activeBasalPattern.isEmpty()) {
                ext.put("basalPattern", basal.activeBasalPattern);
            }
        }

        // pump object for status.json compatibility
        final JSONObject pump = new JSONObject();
        if (rd.reservoirRemainingUnits >= 0) {
            pump.put("reservoir", rd.reservoirRemainingUnits);
        }
        if (pumpPct > 0) {
            final JSONObject bat = new JSONObject();
            bat.put("percent", pumpPct);
            pump.put("battery", bat);
        }
        pump.put("clock", DateUtil.toISOString(System.currentTimeMillis()));
        pump.put("extended", ext);
        root.put("pump", pump);

        final String notes = buildNotes(ext);
        if (notes != null && !notes.isEmpty()) {
            root.put("notes", notes);
        }

        return root;
    }
}

