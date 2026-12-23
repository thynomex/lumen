package com.lumen.audio.update;

import android.util.Log;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compares dotted release versions and SemVer-style prerelease labels. */
public final class VersionUtils {
    private static final String TAG = "VersionUtils";
    private static final Pattern VERSION = Pattern.compile("^([0-9]+(?:\\.[0-9]+)*)(?:-([0-9A-Za-z.-]+))?$");
    private static final Pattern SUFFIX_NUMBER = Pattern.compile("^([A-Za-z-]+)([0-9]+)$");

    private VersionUtils() {}

    public static boolean isNewer(String remoteVersion, String localVersion) {
        try {
            Version remote = parse(remoteVersion);
            Version local = parse(localVersion);
            if (remote == null || local == null) return false;
            int core = compareCore(remote.core, local.core);
            if (core != 0) return core > 0;
            if (remote.prerelease == null) return local.prerelease != null;
            if (local.prerelease == null) return false;
            return comparePrerelease(remote.prerelease, local.prerelease) > 0;
        } catch (RuntimeException error) {
            Log.e(TAG, "Error comparing versions", error);
            return false;
        }
    }

    private static Version parse(String raw) {
        if (raw == null) return null;
        String value = raw.trim().replaceAll("\\s*\\([^)]*\\)", "").trim();
        if (value.startsWith("v") || value.startsWith("V")) value = value.substring(1);
        int plus = value.indexOf('+');
        if (plus >= 0) value = value.substring(0, plus);
        Matcher match = VERSION.matcher(value);
        if (!match.matches()) return null;
        String[] coreText = match.group(1).split("\\.");
        long[] core = new long[coreText.length];
        for (int i = 0; i < coreText.length; i++) core[i] = Long.parseLong(coreText[i]);
        String prerelease = match.group(2);
        if (prerelease != null && prerelease.trim().isEmpty()) return null;
        return new Version(core, prerelease == null ? null : prerelease.toLowerCase(Locale.ROOT));
    }

    private static int compareCore(long[] left, long[] right) {
        int count = Math.max(left.length, right.length);
        for (int i = 0; i < count; i++) {
            long a = i < left.length ? left[i] : 0L;
            long b = i < right.length ? right[i] : 0L;
            if (a != b) return Long.compare(a, b);
        }
        return 0;
    }

    private static int comparePrerelease(String left, String right) {
        List<String> a = prereleaseParts(left);
        List<String> b = prereleaseParts(right);
        int count = Math.min(a.size(), b.size());
        for (int i = 0; i < count; i++) {
            String x = a.get(i);
            String y = b.get(i);
            boolean xNumeric = x.matches("[0-9]+");
            boolean yNumeric = y.matches("[0-9]+");
            int compared;
            if (xNumeric && yNumeric) compared = Long.compare(Long.parseLong(x), Long.parseLong(y));
            else if (xNumeric) compared = -1;
            else if (yNumeric) compared = 1;
            else compared = x.compareTo(y);
            if (compared != 0) return compared;
        }
        return Integer.compare(a.size(), b.size());
    }

    private static List<String> prereleaseParts(String value) {
        List<String> parts = new ArrayList<>();
        for (String segment : value.split("\\.")) {
            Matcher suffix = SUFFIX_NUMBER.matcher(segment);
            if (suffix.matches()) {
                parts.add(suffix.group(1));
                parts.add(suffix.group(2));
            } else {
                parts.add(segment);
            }
        }
        return parts;
    }

    private static final class Version {
        final long[] core;
        final String prerelease;
        Version(long[] core, String prerelease) {
            this.core = core;
            this.prerelease = prerelease;
        }
    }
}
