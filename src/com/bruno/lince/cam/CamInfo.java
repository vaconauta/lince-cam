package com.bruno.lince.cam;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.util.Log;
import android.util.Range;
import android.util.Rational;
import android.util.Size;

/** O que uma câmera aceita de verdade, lido das características do Camera2. */
public final class CamInfo {
    public final String id;
    public final CameraCharacteristics ch;
    public final boolean front, manual, raw, hlg, realtime, curve, ois, eis, flash;
    public final int sensorOri, maxCurve;
    public final Range<Integer> iso, evRange;
    public final Range<Long> exp;
    public final Range<Float> zoom;
    public final float evStep, minFocus;
    public final Rect active;
    public final Size jpeg, rawSize;
    /** RAW10 empacotado pelo ISP (vídeo RAW), modo de detecção de rosto e tamanhos de câmera lenta. */
    public final Size raw10;
    public final int faceMode;
    public final Size slowSize;
    public final boolean slow120, slow240;
    /** Sonda vendor Samsung (mesmo caminho do Rabbit): chaves presentes + encoder APV. */
    public final boolean vendorAiDenoiser, vendorSpecialConfigs, apvEncoder;
    public final String apvName;
    public final int vendorKeyCount;
    public final StreamConfigurationMap map;
    public final Range<Integer>[] fpsRanges;
    final double[][] cm1, cm2, cal1, cal2;
    final int temp1, temp2;

    public CamInfo(CameraManager cm, String id) throws CameraAccessException {
        this.id = id;
        ch = cm.getCameraCharacteristics(id);
        Integer f = ch.get(CameraCharacteristics.LENS_FACING);
        front = f != null && f == CameraMetadata.LENS_FACING_FRONT;
        Integer so = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
        sensorOri = so == null ? 90 : so;
        iso = or(ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE), new Range<>(50, 3200));
        exp = or(ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE), new Range<>(100_000L, 100_000_000L));
        zoom = or(ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE), new Range<>(1f, 1f));
        evRange = or(ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE), new Range<>(0, 0));
        Rational st = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
        evStep = st == null ? 0.1f : st.floatValue();
        Float mf = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        minFocus = mf == null ? 0f : mf;
        int[] caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        manual = has(caps, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR);
        raw = has(caps, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW);
        curve = has(caps, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING);
        boolean h = false;
        if (has(caps, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT)) {
            DynamicRangeProfiles p = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
            h = p != null && p.getSupportedProfiles().contains(DynamicRangeProfiles.HLG10);
        }
        hlg = h;
        Integer mc = ch.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS);
        maxCurve = mc == null ? 32 : mc;
        Integer ts = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
        realtime = ts != null && ts == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;
        ois = has(ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION), CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON);
        eis = has(ch.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES), CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON);
        Boolean fl = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
        flash = fl != null && fl;
        active = or(ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE), new Rect(0, 0, 4000, 3000));
        map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        jpeg = largest(map.getOutputSizes(ImageFormat.JPEG), 4f / 3f);
        rawSize = raw ? largest(map.getOutputSizes(ImageFormat.RAW_SENSOR), 0) : null;
        fpsRanges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Size r10 = null;
        if (raw) {
            Size[] rs = map.getOutputSizes(ImageFormat.RAW10);
            if (rs != null && rs.length > 0) {
                r10 = largest(rs, 0);
                if (map.getOutputMinFrameDuration(ImageFormat.RAW10, r10) > 34_000_000L) r10 = null; // precisa de 30 fps
            }
        }
        raw10 = r10;
        int[] fm = ch.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES);
        int best = 0;
        if (fm != null) for (int m : fm) best = Math.max(best, m);
        faceMode = best;
        Size ss = null;
        boolean s120 = false, s240 = false;
        if (has(caps, CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO)) {
            for (Size z : map.getHighSpeedVideoSizes()) {
                if (z.getWidth() != 1920 || z.getHeight() != 1080) continue;
                ss = z;
                for (Range<Integer> r : map.getHighSpeedVideoFpsRangesFor(z)) {
                    if (r.getLower() == 120 && r.getUpper() == 120) s120 = true;
                    if (r.getLower() == 240 && r.getUpper() == 240) s240 = true;
                }
            }
        }
        slowSize = ss;
        slow120 = s120;
        slow240 = s240;
        cm1 = mat(ch.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1));
        cm2 = mat(ch.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2));
        cal1 = mat(ch.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1));
        cal2 = mat(ch.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2));
        Integer i1 = ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1);
        Byte i2 = ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2);
        temp1 = illuminantK(i1 == null ? 0 : i1);
        temp2 = illuminantK(i2 == null ? 0 : i2);

        // ── sonda vendor: o que o HAL expõe além do padrão (sem chute: só liga o que existe) ──
        boolean aiDen = false, burst = false;
        int vcount = 0;
        try {
            for (android.hardware.camera2.CaptureRequest.Key<?> k : ch.getAvailableCaptureRequestKeys()) {
                String n = k.getName();
                if (n.startsWith("samsung.android.")) vcount++;
                if (n.equals("samsung.android.control.enableAIDenoiser")) aiDen = true;
                if (n.equals("samsung.android.control.burstShotFps")) burst = true;
            }
        } catch (Throwable ignored) { }
        vendorAiDenoiser = aiDen;
        vendorKeyCount = vcount;
        boolean special = false;
        try {
            Object sp = ch.get(new CameraCharacteristics.Key<>("samsung.android.scaler.availableSpecialVideoConfigurations", int[].class));
            special = sp != null;
        } catch (Throwable ignored) { }
        vendorSpecialConfigs = special;
        String apv = null;
        try {
            for (MediaCodecInfo mi : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (!mi.isEncoder()) continue;
                for (String mime : mi.getSupportedTypes())
                    if (MediaFormat.MIMETYPE_VIDEO_APV.equals(mime)) apv = mi.getName();
            }
        } catch (Throwable ignored) { }
        apvEncoder = apv != null;
        apvName = apv;
        Log.i("LinceCamInfo", id + " vendorKeys=" + vcount + " aiDenoiser=" + aiDen + " burstFps=" + burst
                + " specialVideo=" + special + " apv=" + apv);
    }

    public boolean hasFps(int fps) {
        if (fpsRanges == null) return fps <= 30;
        for (Range<Integer> r : fpsRanges) if (r.getLower() == fps && r.getUpper() == fps) return true;
        return false;
    }

    /** A câmera entrega w×h a esse fps numa SurfaceTexture? */
    public boolean supports(int w, int h, int fps) {
        if (!hasFps(fps) || map == null) return false;
        Size want = new Size(w, h);
        boolean found = false;
        for (Size s : map.getOutputSizes(SurfaceTexture.class)) if (s.equals(want)) { found = true; break; }
        if (!found) return false;
        long d = map.getOutputMinFrameDuration(SurfaceTexture.class, want);
        return d <= 1_000_000_000L / fps + 200_000L;
    }

    /** Prévia 4:3 do modo foto. */
    public Size preview43() {
        int[][] want = {{1920, 1440}, {1440, 1080}, {1280, 960}};
        Size[] all = map.getOutputSizes(SurfaceTexture.class);
        for (int[] w : want) for (Size s : all) if (s.getWidth() == w[0] && s.getHeight() == w[1]) return s;
        return largest(all, 4f / 3f);
    }

    public int megapixels() { return Math.round(jpeg.getWidth() * (float) jpeg.getHeight() / 1_000_000f); }

    /** Maior JPEG 4:3 até ~12 MP: tamanho que a ultra-wide consegue entregar (a sessão com JPEG de
     *  50 MP trava a física principal e o HAL nunca troca para a UW no modo foto). */
    public Size jpegSmall() {
        Size[] all = map.getOutputSizes(ImageFormat.JPEG);
        Size best = null;
        if (all != null) for (Size s : all) {
            if (Math.abs(s.getWidth() / (float) s.getHeight() - 4f / 3f) > 0.02f) continue;
            long area = (long) s.getWidth() * s.getHeight();
            if (area > 12_500_000L) continue;
            if (best == null || area > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best != null ? best : jpeg;
    }

    private static boolean has(int[] a, int v) {
        if (a == null) return false;
        for (int x : a) if (x == v) return true;
        return false;
    }

    private static <T> T or(T v, T d) { return v != null ? v : d; }

    private static Size largest(Size[] sizes, float aspect) {
        Size best = null;
        if (sizes == null) return new Size(1920, 1080);
        for (Size s : sizes) {
            if (aspect > 0 && Math.abs(s.getWidth() / (float) s.getHeight() - aspect) > 0.02f) continue;
            if (best == null || (long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best != null ? best : sizes[0];
    }

    private static double[][] mat(ColorSpaceTransform t) {
        if (t == null) return null;
        double[][] m = new double[3][3];
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) m[r][c] = t.getElement(c, r).doubleValue();
        return m;
    }

    /** Iluminante de referência (códigos EXIF/DNG) → temperatura em K. */
    private static int illuminantK(int v) {
        switch (v) {
            case 3: case 17: return 2856;
            case 24: return 3200;
            case 15: return 3450;
            case 2: case 14: return 4150;
            case 18: return 4874;
            case 13: case 23: return 5003;
            case 1: case 4: case 9: case 20: return 5503;
            case 12: return 6430;
            case 10: case 21: return 6504;
            case 19: return 6774;
            case 11: case 22: return 7504;
            default: return 0;
        }
    }
}
