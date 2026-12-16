package com.soulfiremc.plugin.swarm.state;

import java.util.Locale;
import java.util.Optional;

/** Horizontal formation used independently at the general and soldier tiers. */
public enum FormationShape {
    SQUARE,
    LINE,
    COLUMN,
    WEDGE;

    /** Parses a command/API name without depending on the process default locale. */
    public static Optional<FormationShape> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "square", "方块阵" -> Optional.of(SQUARE);
            case "line", "横阵" -> Optional.of(LINE);
            case "column", "纵队" -> Optional.of(COLUMN);
            case "wedge", "楔形阵" -> Optional.of(WEDGE);
            default -> Optional.empty();
        };
    }
}
