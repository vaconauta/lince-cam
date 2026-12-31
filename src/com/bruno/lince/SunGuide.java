package com.bruno.lince;

import java.util.Calendar;
import java.util.TimeZone;

/** Posição do sol (azimute/elevação) pela fórmula NOAA simplificada, sem rede. */
public final class SunGuide {
    private SunGuide() {}

    /** @return {azimute (0=N, 90=E, horário), elevação} em graus. */
    public static float[] position(double latDeg, double lonDeg, long timeMs) {
        double rad = Math.PI / 180.0;
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.setTimeInMillis(timeMs);
        double doy = cal.get(Calendar.DAY_OF_YEAR);
        double hourUtc = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0 + cal.get(Calendar.SECOND) / 3600.0;
        double gamma = 2 * Math.PI / 365.0 * (doy - 1 + (hourUtc - 12) / 24.0);
        double eqtime = 229.18 * (0.000075 + 0.001868 * Math.cos(gamma) - 0.032077 * Math.sin(gamma)
                - 0.014615 * Math.cos(2 * gamma) - 0.040849 * Math.sin(2 * gamma)); // minutos
        double decl = 0.006918 - 0.399912 * Math.cos(gamma) + 0.070257 * Math.sin(gamma)
                - 0.006758 * Math.cos(2 * gamma) + 0.000907 * Math.sin(2 * gamma)
                - 0.002697 * Math.cos(3 * gamma) + 0.00148 * Math.sin(3 * gamma);
        double tst = (hourUtc * 60) % 1440 + eqtime + 4 * lonDeg;
        tst %= 1440;
        if (tst < 0) tst += 1440;
        double ha = (tst < 0 ? tst / 4 + 180 : tst / 4 - 180) * rad;
        double lat = latDeg * rad;
        double el = Math.asin(Math.sin(lat) * Math.sin(decl) + Math.cos(lat) * Math.cos(decl) * Math.cos(ha));
        double cosAz = (Math.sin(decl) - Math.sin(el) * Math.sin(lat)) / (Math.cos(el) * Math.cos(lat));
        cosAz = Math.max(-1, Math.min(1, cosAz));
        double az = Math.acos(cosAz);
        if (ha > 0) az = 2 * Math.PI - az;
        return new float[]{(float) (az / rad), (float) (el / rad)};
    }
}
