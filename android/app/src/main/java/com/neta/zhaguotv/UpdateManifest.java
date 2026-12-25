package com.neta.zhaguotv;

import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONObject;

final class UpdateManifest {
    final int code, minSdk;
    final long bytes;
    final String name, packageName, sha256, url, notes;
    final JSONObject json;
    UpdateManifest(JSONObject json, String installedPackage) throws Exception {
        if (!"neta.hongguo.update".equals(json.getString("schema")) || !"stable".equals(json.getString("channel")))
            throw new IOException("不支持的版本信息格式");
        this.json = json;
        code = json.getInt("versionCode"); minSdk = json.getInt("minSdk");
        name = json.getString("versionName"); packageName = json.getString("packageName");
        if (!("v" + name + "-" + code).equals(json.getString("tag")))
            throw new IOException("版本标签与版本号不一致");
        JSONObject artifact = json.getJSONObject("apk");
        bytes = artifact.getLong("size");
        sha256 = artifact.getString("sha256").toLowerCase(java.util.Locale.ROOT);
        url = artifact.getString("url");
        JSONArray changelog = json.getJSONArray("notes");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < changelog.length(); i++) {
            if (i > 0) text.append('\n');
            text.append(changelog.getString(i));
        }
        notes = text.toString();
        UpdatePolicy.validateVariant(BuildConfig.VARIANT_ID, json.optString("variant", ""), packageName, minSdk);
        UpdatePolicy.validate(packageName, code, name, minSdk, bytes, sha256, url, installedPackage, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);
        if (notes.length() > 16000) throw new IOException("版本说明过长");
    }
}
