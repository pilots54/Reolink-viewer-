// SPDX-License-Identifier: AGPL-3.0-or-later
package com.pilots54.viewer;

/** Installation defaults only; explicit saved settings always take precedence. */
final class PortalDefaults {
    static final String ORIGIN = "https://reolink-server.tailed3ddd.ts.net";
    static final int RTSP_PORT = 8554;
    private PortalDefaults() {}
    static String origin(String saved) { return saved == null ? ORIGIN : saved; }
    static int port(Integer saved) { return saved == null ? RTSP_PORT : saved; }
}
