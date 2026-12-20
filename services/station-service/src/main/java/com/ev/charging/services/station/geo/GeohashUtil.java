package com.ev.charging.services.station.geo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Base-32 Geohash encoder, neighbor-cell resolver, and Haversine distance helper.
 */
public final class GeohashUtil {

    private static final String BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz";
    private static final int[] BITS = {16, 8, 4, 2, 1};
    private static final double EARTH_RADIUS_KM = 6371.0;

    private GeohashUtil() {
    }

    public static String encode(double lat, double lng, int precision) {
        double minLat = -90.0;
        double maxLat = 90.0;
        double minLng = -180.0;
        double maxLng = 180.0;
        boolean evenBit = true;
        int bit = 0;
        int ch = 0;
        StringBuilder sb = new StringBuilder(precision);

        while (sb.length() < precision) {
            if (evenBit) {
                double mid = (minLng + maxLng) / 2.0;
                if (lng >= mid) {
                    ch |= BITS[bit];
                    minLng = mid;
                } else {
                    maxLng = mid;
                }
            } else {
                double mid = (minLat + maxLat) / 2.0;
                if (lat >= mid) {
                    ch |= BITS[bit];
                    minLat = mid;
                } else {
                    maxLat = mid;
                }
            }
            evenBit = !evenBit;
            if (bit < 4) {
                bit++;
            } else {
                sb.append(BASE32.charAt(ch));
                bit = 0;
                ch = 0;
            }
        }
        return sb.toString();
    }

    public static int precisionForRadiusKm(double radiusKm) {
        if (radiusKm <= 1.2) {
            return 6;
        }
        if (radiusKm <= 5.0) {
            return 5;
        }
        if (radiusKm <= 25.0) {
            return 4;
        }
        return 3;
    }

    public static List<String> geohashPrefixesForRadius(double lat, double lng, double radiusKm) {
        int precision = precisionForRadiusKm(radiusKm);
        double[] latLngStep = cellStepDegrees(precision);
        double dLat = latLngStep[0];
        double dLng = latLngStep[1];

        Set<String> prefixes = new LinkedHashSet<>();
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) {
                double sampleLat = clampLat(lat + i * dLat);
                double sampleLng = wrapLng(lng + j * dLng);
                prefixes.add(encode(sampleLat, sampleLng, precision));
            }
        }
        return new ArrayList<>(prefixes);
    }

    public static double[] boundingBox(double lat, double lng, double radiusKm) {
        double latDelta = Math.toDegrees(radiusKm / EARTH_RADIUS_KM);
        double cosLat = Math.max(0.01, Math.cos(Math.toRadians(lat)));
        double lngDelta = Math.toDegrees(radiusKm / (EARTH_RADIUS_KM * cosLat));
        return new double[] {
                Math.max(-90.0, lat - latDelta),
                Math.min(90.0, lat + latDelta),
                Math.max(-180.0, lng - lngDelta),
                Math.min(180.0, lng + lngDelta)
        };
    }

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2.0);
        double sinLng = Math.sin(dLng / 2.0);
        double a = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        return 2.0 * EARTH_RADIUS_KM * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    private static double[] cellStepDegrees(int precision) {
        return switch (precision) {
            case 6 -> new double[] {0.0055, 0.011};
            case 5 -> new double[] {0.044, 0.044};
            case 4 -> new double[] {0.176, 0.352};
            default -> new double[] {1.41, 1.41};
        };
    }

    private static double clampLat(double lat) {
        return Math.max(-89.9999, Math.min(89.9999, lat));
    }

    private static double wrapLng(double lng) {
        if (lng < -180.0) {
            return lng + 360.0;
        }
        if (lng > 180.0) {
            return lng - 360.0;
        }
        return lng;
    }
}
