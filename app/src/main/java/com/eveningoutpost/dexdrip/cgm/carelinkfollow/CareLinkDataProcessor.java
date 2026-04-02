package com.eveningoutpost.dexdrip.cgm.carelinkfollow;

import com.eveningoutpost.dexdrip.Home;
import com.eveningoutpost.dexdrip.models.BgReading;
import com.eveningoutpost.dexdrip.models.DateUtil;
import com.eveningoutpost.dexdrip.models.Sensor;
import com.eveningoutpost.dexdrip.models.Treatments;
import com.eveningoutpost.dexdrip.models.UserError;
import com.eveningoutpost.dexdrip.utilitymodels.Inevitable;
import com.eveningoutpost.dexdrip.utilitymodels.Pref;
import com.eveningoutpost.dexdrip.utilitymodels.PumpStatus;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.Alarm;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.Marker;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.RecentData;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.SensorGlucose;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.TextMap;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.nightscout.CareLinkNightscoutDeviceStatusUploader;
import com.eveningoutpost.dexdrip.cgm.carelinkfollow.nightscout.MedtronicDeviceStatusBuilder;
import com.eveningoutpost.dexdrip.services.SyncService;
import com.eveningoutpost.dexdrip.xdrip;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.eveningoutpost.dexdrip.models.BgReading.SPECIAL_FOLLOWER_PLACEHOLDER;
import static com.eveningoutpost.dexdrip.models.Treatments.pushTreatmentSyncToWatch;


/**
 * Medtronic CareLink Data Processor
 * - process CareLink data and convert to xDrip internal data
 * - update xDrip internal data
 */
public class CareLinkDataProcessor {


    private static final String TAG = "CareLinkFollowDP";
    private static final boolean D = false;

    private static final String SOURCE_CARELINK_FOLLOW = "CareLink Follow";
    private static final String CARELINK_BASAL_NOTE_PREFIX = "CL_BASAL:";
    /**
     * Only {@code AUTO_BASAL_DELIVERY} amounts strictly below this are sent as Temp Basal (micro-basal).
     * Larger auto-basal records from CareLink are manual boluses (same marker type, different dose).
     */
    private static final double CARELINK_MICRO_BASAL_MAX_UNITS = 0.1;

    private static final SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    static synchronized void processData(final RecentData recentData, final boolean live) {

        List<SensorGlucose> filteredSgList;
        List<Marker> filteredMarkerList;

        UserError.Log.d(TAG, "Start processsing data...");

        //SKIP ALL IF EMPTY!!!
        if (recentData == null) {
            UserError.Log.e(TAG, "Recent data is null, processing stopped!");
            return;
        }

        CareLinkFollowRecentStore.update(recentData);

        if (recentData.sgs == null) UserError.Log.d(TAG, "SGs is null!");

        // SG timestamps can be wrong when NGP pump is not connected; still process markers (basal/bolus)
        final boolean skipSensorGlucoseOnly =
                recentData.isNGP() && !recentData.pumpCommunicationState;
        if (skipSensorGlucoseOnly) {
            UserError.Log.d(TAG, "Not connected to pump => skip SG only, markers still processed");
        }

        //SENSOR GLUCOSE (if available)
        if (!skipSensorGlucoseOnly && recentData.sgs != null) {

            final BgReading lastBg = BgReading.lastNoSenssor();
            final long lastBgTimestamp = lastBg != null ? lastBg.timestamp : 0;

            //create filtered sortable SG list
            filteredSgList = new ArrayList<>();
            for (SensorGlucose sg : recentData.sgs) {
                //SG DateTime is null (sensor expired?)
                if (sg != null && sg.getDate() != null) {
                    filteredSgList.add(sg);
                }
            }

            if (filteredSgList.size() > 0) {

                final Sensor sensor = Sensor.createDefaultIfMissing();
                sensor.save();

                // place in order of oldest first
                Collections.sort(filteredSgList, (o1, o2) -> o1.getDate().compareTo(o2.getDate()));

                for (final SensorGlucose sg : filteredSgList) {

                    //Not EPOCH 0 (warmup?)
                    if (sg.getDate().getTime() > 1) {

                        //Not in the future
                        if (sg.getDate().getTime() < new Date().getTime() + 300_000) {

                            //Not 0 SG (not calibrated?)
                            if (sg.sg > 0) {

                                //newer than last BG
                                if (sg.getDate().getTime() > lastBgTimestamp) {

                                    if (sg.getDate().getTime() > 0) {

                                        //New entry
                                        if (BgReading.getForPreciseTimestamp(sg.getDate().getTime(), 10_000) == null) {
                                            UserError.Log.d(TAG, "NEW NEW NEW New entry: " + sg.toS());

                                            if (live) {
                                                final BgReading bg = new BgReading();
                                                bg.timestamp = sg.getDate().getTime();
                                                bg.calculated_value = (double) sg.sg;
                                                bg.raw_data = SPECIAL_FOLLOWER_PLACEHOLDER;
                                                bg.filtered_data = (double) sg.sg;
                                                bg.noise = "";
                                                bg.uuid = UUID.randomUUID().toString();
                                                bg.calculated_value_slope = 0;
                                                bg.sensor = sensor;
                                                bg.sensor_uuid = sensor.uuid;
                                                bg.source_info = SOURCE_CARELINK_FOLLOW;
                                                bg.save();
                                                bg.find_slope();
                                                Inevitable.task("entry-proc-post-pr", 500, () -> {
                                                    bg.postProcess(false);
                                                    SyncService.startSyncService(0);
                                                });
                                            }
                                        }
                                    } else {
                                        UserError.Log.e(TAG, "Could not parse a timestamp from: " + sg.toS());
                                    }
                                }

                            } else {
                                UserError.Log.d(TAG, "SG is 0 (calibration missed?)");
                            }

                        } else {
                            UserError.Log.d(TAG, "SG DateTime is 0 (warmup phase?)");
                        }
                    } else {
                        UserError.Log.d(TAG, "SG DateTime in future: " + sg.datetime);
                    }
                }
            }
        }


        //MARKERS (if available)
        if (recentData.markers != null) {

            //Filter markers
            filteredMarkerList = new ArrayList<>();
            for (Marker marker : recentData.markers) {
                if (marker != null && marker.type != null && marker.getDate() != null) {
                    filteredMarkerList.add(marker);
                }
            }

            if (filteredMarkerList.size() > 0) {
                //sort markers by time
                Collections.sort(filteredMarkerList, (o1, o2) -> o1.getDate().compareTo(o2.getDate()));

                //process markers one-by-one
                for (Marker marker : filteredMarkerList) {

                    if (marker.type.equals(Marker.MARKER_TYPE_INSULIN)) {

                        // INSULIN markers are always bolus/correction in Nightscout — never Temp Basal
                        if (recentData.isNGP() || recentData.isCGM()) {
                            double insulin = 0;
                            if (marker.getInsulinAmount() != null) {
                                insulin = marker.getInsulinAmount();
                            }
                            if (insulin != 0) {
                                saveCareLinkInsulinTreatment(marker, 0, insulin);
                            }
                        }
                    } else if (marker.type.equals(Marker.MARKER_TYPE_AUTO_BASAL)) {
                        // CareLink uses AUTO_BASAL_DELIVERY for micro-basal and for larger manual boluses
                        final Double amt = marker.getAutoBasalAmount();
                        if (amt == null || amt <= 0) {
                            continue;
                        }
                        final boolean microBasal = isCareLinkMicroBasalDelivery(amt);
                        if (microBasal && Pref.getBoolean("clfollow_download_basal", true)) {
                            createCareLinkBasalTreatment(marker.getDate().getTime(), amt);
                        } else if (!microBasal) {
                            saveCareLinkInsulinTreatment(marker, 0, amt);
                        }

                    }

                }
            }
        }

        //PUMP INFO (Pump Status) — IoB с помпы CareLink только при непустом amount
        boolean pumpFields = false;
        if (recentData.isNGP() || recentData.isCC() || recentData.isGM()) {
            PumpStatus.setReservoir(recentData.reservoirRemainingUnits);
            PumpStatus.setBattery(recentData.getDeviceBatteryLevel());
            pumpFields = true;
        }
        if (recentData.activeInsulin != null && recentData.activeInsulin.amount != null) {
            PumpStatus.setBolusIoB(recentData.activeInsulin.amount);
            pumpFields = true;
        }
        try {
            final JSONObject ext = MedtronicDeviceStatusBuilder.buildExtended(recentData);
            if (ext != null && ext.length() > 0) {
                PumpStatus.setExtended(ext);
                pumpFields = true;
            }
        } catch (Exception ignored) {
            // best effort: extended fields should never break processing
        }
        if (pumpFields) {
            PumpStatus.syncUpdate();
        }

        // Nightscout devicestatus: расширенные поля CareLink (сенсор/калибровка/заряды)
        CareLinkNightscoutDeviceStatusUploader.maybeUpload(recentData, xdrip.getAppContext());

    }

    private static void saveCareLinkInsulinTreatment(final Marker marker, final double carbs, final double insulin) {
        final long ts = marker.getDate().getTime();
        if (!newTreatment(carbs, insulin, ts)) {
            return;
        }
        final Treatments t = Treatments.createCareLinkFollowInsulin(
                carbs, insulin, ts, isCareLinkCorrectionInsulin(marker));
        if (t == null) {
            return;
        }
        if (Home.get_show_wear_treatments()) {
            pushTreatmentSyncToWatch(t, true);
        }
        UserError.Log.d(TAG, "NEW TREATMENT: " + treatmentToString(t));
    }

    private static boolean isCareLinkCorrectionInsulin(final Marker marker) {
        String bolusType = marker.bolusType;
        if (bolusType == null && marker.data != null && marker.data.dataValues != null) {
            bolusType = marker.data.dataValues.bolusType;
        }
        if (bolusType != null) {
            final String u = bolusType.toUpperCase(Locale.US);
            if (u.contains("CORRECT") || u.contains("RECOMMENDED")) {
                return true;
            }
        }
        if (marker.data != null && marker.data.dataValues != null
                && marker.data.dataValues.insulinType != null) {
            final String u = marker.data.dataValues.insulinType.toUpperCase(Locale.US);
            if (u.contains("CORRECT")) {
                return true;
            }
        }
        if (marker.activationType != null) {
            final String u = marker.activationType.toUpperCase(Locale.US);
            if (u.contains("CORRECT")) {
                return true;
            }
        }
        return false;
    }

    private static void createCareLinkBasalTreatment(final long timestamp, final double basalAmount) {
        if (!isNewCareLinkBasalMicro(timestamp, basalAmount)) {
            return;
        }
        final Treatments t = Treatments.createCareLinkFollowBasalMicro(basalAmount, timestamp);
        if (t == null) {
            return;
        }
        if (Home.get_show_wear_treatments()) {
            pushTreatmentSyncToWatch(t, true);
        }
        UserError.Log.d(TAG, "NEW BASAL TREATMENT: " + treatmentToString(t));
    }

    private static boolean isValidMicroBasalAmount(final Double amount) {
        if (amount == null || amount <= 0) {
            return false;
        }
        final double integerPart = Math.rint(amount);
        final double fractional = Math.abs(amount - integerPart);
        return fractional > 0.000001d;
    }

    /**
     * Micro-basal via CareLink: only for {@code AUTO_BASAL_DELIVERY}, amount &lt; 0.1 U and non-integer fraction.
     */
    private static boolean isCareLinkMicroBasalDelivery(final double units) {
        if (units <= 0) {
            return false;
        }
        if (units + 1e-6 >= CARELINK_MICRO_BASAL_MAX_UNITS) {
            return false;
        }
        return isValidMicroBasalAmount(units);
    }

    /**
     * Dedupe basal micro: do not use {@link #newTreatment} — bolus at same timestamp with same units blocks basal.
     */
    private static boolean isNewCareLinkBasalMicro(final long timestamp, final double basalAmount) {
        final List<Treatments> atTs = Treatments.listByTimestamp(timestamp);
        if (atTs == null) {
            return true;
        }
        for (Treatments existing : atTs) {
            if (!"Temp Basal".equals(existing.eventType)) {
                continue;
            }
            if (existing.notes != null && existing.notes.startsWith(CARELINK_BASAL_NOTE_PREFIX)) {
                try {
                    final double prev = Double.parseDouble(
                            existing.notes.substring(CARELINK_BASAL_NOTE_PREFIX.length()).trim());
                    if (Math.abs(prev - basalAmount) < 1e-9) {
                        return false;
                    }
                } catch (Exception ignored) {
                    //
                }
            }
        }
        return true;
    }

    //Check if treatment is new (no identical entry (timestamp, carbs, insulin) exists)
    protected static boolean newTreatment(double carbs, double insulin, long timestamp) {

        List<Treatments> treatmentsList;
        //Treatment with same timestamp and carbs + insulin exists?
        treatmentsList = Treatments.listByTimestamp(timestamp);
        if (treatmentsList != null) {
            for (Treatments treatments : treatmentsList) {
                if (treatments.carbs == carbs && treatments.insulin == insulin)
                    return false;
            }
        }
        return true;
    }


    //Create notification from CareLink messageId
    protected static boolean addNotification(Date date, String deviceFamily, String messageId, String faultId) {

        if (deviceFamily != null && messageId != null)
            return addNotification(date, TextMap.getNotificationMessage(deviceFamily, messageId, faultId));
        else
            return false;

    }

    //Create notification from CareLink Alarm
    protected static boolean addNotification(Date date, String deviceFamily, Alarm alarm) {

        if (deviceFamily != null && alarm != null && alarm.kind != null)
            return addNotification(date, TextMap.getAlarmMessage(deviceFamily, alarm));
        else
            return false;

    }

    //Create notification from CareLink note info
    protected static boolean addNotification(Date date, String noteText) {

        //Valid date
        if (date != null && noteText != null) {
            //New note
            if (newNote(noteText, date.getTime())) {
                //create_note in Treatment is not good, because of automatic link to other treatments in 5 mins range
                Treatments note = new Treatments();
                note.notes = noteText;
                note.timestamp = date.getTime();
                note.created_at = DateUtil.toISOString(note.timestamp);
                note.uuid = UUID.randomUUID().toString();
                note.enteredBy = SOURCE_CARELINK_FOLLOW;
                note.save();
                if (Home.get_show_wear_treatments())
                    pushTreatmentSyncToWatch(note, true);
                return true;
            }
        }

        return false;

    }


    //Check note is new
    protected static boolean newNote(String note, long timestamp) {

        List<Treatments> treatmentsList;
        //Treatment with same timestamp and note text exists?
        treatmentsList = Treatments.listByTimestamp(timestamp);
        if (treatmentsList != null) {
            for (Treatments treatments : treatmentsList) {
                if (treatments.notes.contains(note))
                    return false;
            }
        }

        return true;

    }

    protected static String treatmentToString(Treatments treatments){
        return DateUtil.toISOString(treatments.timestamp) + " - "
                + String.format("%.3f", treatments.insulin) + "U "
                + String.format("%.0f", treatments.carbs) + "g ";
    }

}