package com.soulfiremc.plugin.aiagent.service;

import java.util.List;

/** Fully parsed and range-checked action; only these values reach the optional-plugin bridge. */
public record ValidatedAction(
    String type,
    String target,
    String root,
    String name,
    String parent,
    String title,
    String shape,
    double x,
    double y,
    double z,
    double distance,
    int count,
    int tier,
    boolean enabled,
    List<String> roster,
    String reason
) {
    public ValidatedAction {
        roster = roster == null ? List.of() : List.copyOf(roster);
        reason = reason == null ? "" : reason;
    }
}
