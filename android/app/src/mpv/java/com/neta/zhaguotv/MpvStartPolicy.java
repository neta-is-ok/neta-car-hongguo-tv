package com.neta.zhaguotv;

/** Keeps native start attempts behind session identity and Surface readiness. */
final class MpvStartPolicy {
    private MpvStartPolicy() {}

    static boolean mayStart(boolean currentSession, boolean sessionAlreadyHasPlayer, boolean surfaceValid) {
        return currentSession && !sessionAlreadyHasPlayer && surfaceValid;
    }
}
