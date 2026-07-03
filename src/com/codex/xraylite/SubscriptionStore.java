package com.codex.xraylite;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;

import org.json.JSONArray;
import org.json.JSONObject;

import android.content.Context;

/** Persistent subscription catalogue. Profiles remain in ProfileStore and carry
 * lightweight _xl_* ownership fields which are stripped before Xray sees them. */
final class SubscriptionStore {
    static final String PROFILE_SUB_ID = "_xl_subscription_id";
    static final String PROFILE_SUB_NAME = "_xl_subscription_name";

    private SubscriptionStore() {}

    static File file(Context context) {
        return new File(context.getFilesDir(), "subscriptions.json");
    }

    static JSONArray load(Context context) {
        File source = file(context);
        File backup = new File(source.getAbsolutePath() + ".bak");
        if (!source.exists() && !backup.exists()) return new JSONArray();
        try {
            return read(source);
        } catch (Exception broken) {
            try { return read(backup); } catch (Exception ignored) { return new JSONArray(); }
        }
    }

    static void save(Context context, JSONArray subscriptions) throws Exception {
        File target = file(context);
        File temporary = new File(target.getAbsolutePath() + ".tmp");
        File backup = new File(target.getAbsolutePath() + ".bak");
        FileOutputStream output = new FileOutputStream(temporary, false);
        output.write(subscriptions.toString().getBytes("UTF-8"));
        output.flush();
        output.getFD().sync();
        output.close();
        if (backup.exists() && !backup.delete()) throw new Exception("subscriptions backup delete");
        if (target.exists() && !target.renameTo(backup)) throw new Exception("subscriptions backup");
        if (!temporary.renameTo(target)) {
            if (backup.exists()) backup.renameTo(target);
            throw new Exception("subscriptions rename");
        }
        if (backup.exists()) backup.delete();
    }

    static void migrateLegacy(Context context) {
        JSONArray subscriptions = load(context);
        if (subscriptions.length() > 0) return;
        String url = AppPrefs.get(context).getString(AppPrefs.SUBSCRIPTION, "");
        if (url.length() == 0) return;
        try {
            JSONObject item = create("VNI Hosting", url);
            item.put("upload", AppPrefs.get(context).getLong(AppPrefs.QUOTA_UPLOAD, 0));
            item.put("download", AppPrefs.get(context).getLong(AppPrefs.QUOTA_DOWNLOAD, 0));
            item.put("total", AppPrefs.get(context).getLong(AppPrefs.QUOTA_TOTAL, 0));
            item.put("expire", AppPrefs.get(context).getLong(AppPrefs.QUOTA_EXPIRE, 0));
            subscriptions.put(item);
            save(context, subscriptions);

            JSONArray profiles = ProfileStore.load(context);
            for (int i = 0; i < profiles.length(); i++) {
                JSONObject profile = profiles.optJSONObject(i);
                if (profile == null) continue;
                profile.put(PROFILE_SUB_ID, item.getString("id"));
                profile.put(PROFILE_SUB_NAME, item.getString("name"));
            }
            ProfileStore.save(context, profiles);
        } catch (Exception ignored) {}
    }

    static JSONObject create(String name, String url) throws Exception {
        JSONObject item = new JSONObject();
        item.put("id", stableId(url));
        item.put("name", name == null || name.trim().length() == 0 ? "Подписка" : name.trim());
        item.put("url", SubscriptionFetcher.normalize(url));
        item.put("enabled", true);
        item.put("updated", 0);
        item.put("upload", 0);
        item.put("download", 0);
        item.put("total", 0);
        item.put("expire", 0);
        item.put("announce", "");
        item.put("updateInterval", 0);
        return item;
    }

    static String stableId(String url) {
        String value = SubscriptionFetcher.normalize(url == null ? "" : url.trim());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes("UTF-8"));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) hex.append(String.format("%02x", digest[i] & 255));
            return "sub-" + hex.toString();
        } catch (Exception ignored) {
            return "sub-" + Integer.toHexString(value.hashCode());
        }
    }

    static JSONObject find(JSONArray subscriptions, String id) {
        if (id == null) return null;
        for (int i = 0; i < subscriptions.length(); i++) {
            JSONObject item = subscriptions.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) return item;
        }
        return null;
    }

    static JSONObject findByUrl(JSONArray subscriptions, String url) {
        String normalized = SubscriptionFetcher.normalize(url == null ? "" : url.trim());
        for (int i = 0; i < subscriptions.length(); i++) {
            JSONObject item = subscriptions.optJSONObject(i);
            if (item != null && normalized.equals(SubscriptionFetcher.normalize(
                    item.optString("url")))) return item;
        }
        return null;
    }

    static int indexOf(JSONArray subscriptions, String id) {
        for (int i = 0; i < subscriptions.length(); i++) {
            JSONObject item = subscriptions.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) return i;
        }
        return -1;
    }

    static JSONArray without(JSONArray source, String id) {
        JSONArray result = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            JSONObject item = source.optJSONObject(i);
            if (item != null && !id.equals(item.optString("id"))) result.put(item);
        }
        return result;
    }

    private static JSONArray read(File source) throws Exception {
        FileInputStream input = new FileInputStream(source);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new JSONArray(new String(output.toByteArray(), "UTF-8"));
        } finally {
            input.close();
        }
    }
}
