package com.bcb.pmb.update;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One release, as published on the release host of this build.
 *
 * @param host      display name of that host, as shown in the UI (this build only knows one)
 * @param version   tag without the leading v, e.g. 1.2.6
 * @param tag       tag as published, e.g. v1.2.6
 * @param kind      jar (can be applied in place) | installer (needs the setup program) | none
 * @param assetName file name of the preferred asset
 * @param assetUrl  direct download URL of the preferred asset
 * @param assetSize size in bytes, 0 when the host does not report it
 * @param sha256Url URL of the checksum asset, empty when the release has none
 * @param pageUrl   human-readable release page
 */
public record ReleaseInfo(
        String host,
        String version,
        String tag,
        String notes,
        String publishedAt,
        String kind,
        String assetName,
        String assetUrl,
        long assetSize,
        String sha256Url,
        String pageUrl) {

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("host", host);
        m.put("version", version);
        m.put("tag", tag);
        m.put("kind", kind);
        m.put("asset_name", assetName);
        m.put("asset_url", assetUrl);
        m.put("asset_size", assetSize);
        m.put("sha256_url", sha256Url);
        m.put("page_url", pageUrl);
        m.put("published_at", publishedAt);
        m.put("notes", notes);
        return m;
    }
}
