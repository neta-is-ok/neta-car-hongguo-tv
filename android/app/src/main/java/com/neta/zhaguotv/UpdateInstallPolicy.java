package com.neta.zhaguotv;

/** Keep installer fallback order explicit and testable across Android editions. */
final class UpdateInstallPolicy {
    static final String VIEW = "view";
    static final String INSTALL_PACKAGE = "install_package";
    static final String SESSION = "session";

    private UpdateInstallPolicy() {}

    static String[] fallbackRoutes(boolean skipView) {
        return skipView ? new String[]{INSTALL_PACKAGE} : new String[]{VIEW, INSTALL_PACKAGE};
    }

    static String retryRoute(String attemptedRoute) {
        return VIEW.equals(attemptedRoute) ? INSTALL_PACKAGE : VIEW;
    }

}
