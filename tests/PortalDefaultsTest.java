// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;
final class PortalDefaultsTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        check(PortalDefaults.origin(null).equals("https://reolink-server.tailed3ddd.ts.net"), "fresh installation origin");
        check(PortalDefaults.port(null) == 8554, "fresh installation port");
        check(CameraSync.origin(PortalDefaults.origin(null)).equals(PortalDefaults.ORIGIN), "default origin is valid");
        check(PortalDefaults.origin("https://custom.example.test").equals("https://custom.example.test"), "keep saved custom origin");
        check(PortalDefaults.port(9554) == 9554, "keep saved custom port");
        check(PortalDefaults.origin("").isEmpty(), "keep explicitly empty saved origin");
        System.out.println("Portal defaults tests passed");
    }
}
