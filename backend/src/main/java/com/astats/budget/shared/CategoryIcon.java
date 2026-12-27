package com.astats.budget.shared;

import java.util.Locale;

/** The icons a category can have. The contract lists the same keys, which a test checks. */
public enum CategoryIcon {
    HOME,
    UTENSILS,
    CAR,
    PLUG,
    HEART_PULSE,
    FILM,
    SHOPPING_BAG,
    CIRCLE_ELLIPSIS,
    BRIEFCASE,
    LAPTOP,
    GIFT,
    PIGGY_BANK,
    WALLET,
    GRADUATION_CAP,
    PLANE,
    BABY,
    PAW_PRINT,
    DUMBBELL,
    SMARTPHONE,
    BOOK,
    COFFEE,
    TAG;

    /** The contract and database value, e.g. {@code heart-pulse}. */
    public String key() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** The icon for a key; anything else throws IllegalArgumentException. */
    public static CategoryIcon fromKey(String key) {
        for (CategoryIcon icon : values()) {
            if (icon.key().equals(key)) {
                return icon;
            }
        }
        throw new IllegalArgumentException("unknown icon");
    }
}
