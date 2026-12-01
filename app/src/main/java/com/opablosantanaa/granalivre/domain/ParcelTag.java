package com.opablosantanaa.granalivre.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ParcelTag {
    private static final Pattern TAG = Pattern.compile(
            "(?i)[\\s\\-–(]*(?:parc(?:ela)?\\.?\\s*)?(?<!\\d)(\\d{1,2})\\s*(?:/|de)\\s*(\\d{1,2})\\)?\\s*$");

    public final int number;
    public final int total;
    public final String base;

    private ParcelTag(int number, int total, String base) {
        this.number = number;
        this.total = total;
        this.base = base;
    }

    public int remaining() {
        return total - number + 1;
    }

    public static ParcelTag parse(String description) {
        if (description == null) return null;
        Matcher m = TAG.matcher(description);
        if (!m.find()) return null;
        int number = Integer.parseInt(m.group(1));
        int total = Integer.parseInt(m.group(2));
        if (total < 2 || number < 1 || number > total) return null;
        String base = description.substring(0, m.start()).trim();
        if (base.isEmpty()) return null;
        return new ParcelTag(number, total, base);
    }
}
