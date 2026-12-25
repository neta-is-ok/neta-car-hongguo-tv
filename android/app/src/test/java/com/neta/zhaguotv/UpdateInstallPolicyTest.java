package com.neta.zhaguotv;

import org.junit.Test;
import static org.junit.Assert.*;

public class UpdateInstallPolicyTest {
    @Test public void fallbackAfterSessionUsesSystemViewBeforeInstallPackage() {
        assertArrayEquals(new String[]{UpdateInstallPolicy.VIEW, UpdateInstallPolicy.INSTALL_PACKAGE},
                UpdateInstallPolicy.fallbackRoutes(false));
        assertArrayEquals(new String[]{UpdateInstallPolicy.INSTALL_PACKAGE}, UpdateInstallPolicy.fallbackRoutes(true));
    }

    @Test public void retryAfterReturningFromInstallerOffersTheOtherIntent() {
        assertEquals(UpdateInstallPolicy.INSTALL_PACKAGE, UpdateInstallPolicy.retryRoute(UpdateInstallPolicy.VIEW));
        assertEquals(UpdateInstallPolicy.VIEW, UpdateInstallPolicy.retryRoute(UpdateInstallPolicy.INSTALL_PACKAGE));
        assertEquals(UpdateInstallPolicy.VIEW, UpdateInstallPolicy.retryRoute(UpdateInstallPolicy.SESSION));
        assertEquals(UpdateInstallPolicy.VIEW, UpdateInstallPolicy.retryRoute(""));
    }

    @Test public void recommendedAppRoutesRemainUnchanged() {
        assertArrayEquals(new String[]{UpdateInstallPolicy.VIEW, UpdateInstallPolicy.INSTALL_PACKAGE,
                UpdateInstallPolicy.SETTINGS}, UpdateInstallPolicy.routes(false));
        assertArrayEquals(new String[]{UpdateInstallPolicy.VIEW, UpdateInstallPolicy.INSTALL_PACKAGE,
                UpdateInstallPolicy.SESSION}, UpdateInstallPolicy.routes(true));
        assertTrue(UpdateInstallPolicy.canUsePackageInstallerSession(23, false));
        assertFalse(UpdateInstallPolicy.canUsePackageInstallerSession(26, false));
        assertTrue(UpdateInstallPolicy.canUsePackageInstallerSession(34, true));
    }
}
