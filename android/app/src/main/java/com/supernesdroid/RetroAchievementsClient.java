package com.supernesdroid;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class RetroAchievementsClient {

    public static class Achievement {
        public final int id;
        public final String title;
        public final String description;
        public final int points;
        public final boolean unlocked;
        public final String badgeName;

        public Achievement(int id, String title, String description, int points, boolean unlocked, String badgeName) {
            this.id = id;
            this.title = title;
            this.description = description;
            this.points = points;
            this.unlocked = unlocked;
            this.badgeName = badgeName == null ? "" : badgeName;
        }

        public String getBadgeUrl() {
            if (badgeName.isEmpty()) return null;
            return "https://media.retroachievements.org/Badge/" + badgeName + (unlocked ? ".png" : "_lock.png");
        }
    }

    public static class LibraryGameProgress {
        public final int gameId;
        public final String gameTitle;
        public final int unlockedCount;
        public final List<Achievement> achievements;

        public LibraryGameProgress(int gameId, String gameTitle, int unlockedCount, List<Achievement> achievements) {
            this.gameId = gameId;
            this.gameTitle = gameTitle;
            this.unlockedCount = unlockedCount;
            this.achievements = achievements;
        }
    }

    public static class LoginResult {
        public final boolean success;
        public final String message;

        public LoginResult(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }

    private static final String TAG = "RA_CLIENT";
    private static final String API_URL = "https://retroachievements.org/dorequest.php";
    private static final String PREFS = "ra_prefs";

    private final SharedPreferences prefs;
    private String username = "";
    private String token = "";
    private int score = 0;
    private String lastError = "";

    private int activeGameId = 0;
    private String activeGameTitle = "";
    private String activeRomMd5 = "";
    private final List<Achievement> achievements = new ArrayList<>();
    private final Map<String, LibraryGameProgress> libraryCache = new HashMap<>();

    public RetroAchievementsClient(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        username = prefs.getString("user", "");
        token = prefs.getString("token", "");
        score = prefs.getInt("score", 0);
    }

    public boolean isLoggedIn() {
        return !username.isEmpty() && !token.isEmpty();
    }

    public String getUsername() {
        return username;
    }

    public int getScore() {
        return score;
    }

    public int getActiveGameId() {
        return activeGameId;
    }

    public String getActiveGameTitle() {
        return activeGameTitle;
    }

    public List<Achievement> getAchievements() {
        return achievements;
    }

    public String getLastError() {
        return lastError;
    }

    public void logout() {
        username = "";
        token = "";
        score = 0;
        activeGameId = 0;
        activeGameTitle = "";
        achievements.clear();
        synchronized (libraryCache) {
            libraryCache.clear();
        }
        prefs.edit().clear().apply();
    }

    public LibraryGameProgress getLibraryProgress(String key) {
        synchronized (libraryCache) {
            return libraryCache.get(key);
        }
    }

    public LibraryGameProgress syncLibraryRom(String key, byte[] romBytes) {
        if (!isLoggedIn() || romBytes == null || romBytes.length == 0) return null;
        synchronized (libraryCache) {
            if (libraryCache.containsKey(key)) return libraryCache.get(key);
        }
        String md5 = computeSnesMd5(romBytes);
        if (md5.isEmpty()) return null;
        try {
            JSONObject idResp = getRequest("r=gameid&m=" + enc(md5));
            int gameId = idResp.optInt("GameID", 0);
            if (gameId <= 0) {
                LibraryGameProgress empty = new LibraryGameProgress(0, "", 0, new ArrayList<>());
                synchronized (libraryCache) { libraryCache.put(key, empty); }
                return empty;
            }

            Set<Integer> unlockedIds = new HashSet<>();
            JSONObject unlocksResp = getRequest("r=unlocks&u=" + enc(username) + "&t=" + enc(token) + "&g=" + gameId + "&h=0");
            JSONArray userUnlocks = unlocksResp.optJSONArray("UserUnlocks");
            if (userUnlocks != null) {
                for (int i = 0; i < userUnlocks.length(); i++) {
                    unlockedIds.add(userUnlocks.optInt(i));
                }
            }

            List<Achievement> list = new ArrayList<>();
            String title = "Jogo #" + gameId;
            JSONObject patchResp = getRequest("r=patch&u=" + enc(username) + "&t=" + enc(token) + "&g=" + gameId);
            JSONObject patchData = patchResp.optJSONObject("PatchData");
            if (patchData != null) {
                title = patchData.optString("Title", title);
                JSONArray arr = patchData.optJSONArray("Achievements");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject a = arr.optJSONObject(i);
                        if (a == null) continue;
                        int aid = a.optInt("ID", 0);
                        list.add(new Achievement(
                                aid,
                                a.optString("Title", "Conquista"),
                                a.optString("Description", ""),
                                a.optInt("Points", 0),
                                unlockedIds.contains(aid),
                                a.optString("BadgeName", "")
                        ));
                    }
                }
            }
            int unlockedCount = 0;
            for (Achievement a : list) {
                if (a.unlocked) unlockedCount++;
            }
            LibraryGameProgress prog = new LibraryGameProgress(gameId, title, unlockedCount, list);
            synchronized (libraryCache) { libraryCache.put(key, prog); }
            return prog;
        } catch (Exception e) {
            return null;
        }
    }

    public LoginResult login(String user, String password) {
        lastError = "";
        try {
            String body = "r=login&u=" + enc(user.trim()) + "&p=" + enc(password);
            JSONObject json = postRequest(body);
            if (json.optBoolean("Success", false)) {
                username = json.optString("User", user.trim());
                token = json.optString("Token", "");
                score = json.optInt("Score", 0);
                prefs.edit()
                        .putString("user", username)
                        .putString("token", token)
                        .putInt("score", score)
                        .apply();
                Log.i(TAG, "Login OK for " + username);
                return new LoginResult(true, "Conectado como " + username + " (" + score + " pts)");
            }
            String err = json.optString("Error", "Falha no login RetroAchievements");
            lastError = err;
            Log.w(TAG, "Login failed: " + err);
            return new LoginResult(false, err);
        } catch (Exception e) {
            lastError = "Erro: " + e.getClass().getSimpleName() + " - " + e.getMessage();
            Log.e(TAG, "Login exception", e);
            return new LoginResult(false, lastError);
        }
    }

    public static String computeSnesMd5(byte[] rom) {
        if (rom == null || rom.length == 0) return "";
        try {
            int offset = (rom.length % 1024 == 512) ? 512 : 0;
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update(rom, offset, rom.length - offset);
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(32);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public void identifyAndSyncGame(byte[] romBytes) {
        activeGameId = 0;
        activeGameTitle = "";
        achievements.clear();
        activeRomMd5 = computeSnesMd5(romBytes);
        if (activeRomMd5.isEmpty() || !isLoggedIn()) return;

        try {
            JSONObject idResp = getRequest("r=gameid&m=" + enc(activeRomMd5));
            int gameId = idResp.optInt("GameID", 0);
            if (gameId <= 0) return;
            activeGameId = gameId;

            Set<Integer> unlockedIds = new HashSet<>();
            JSONObject unlocksResp = getRequest("r=unlocks&u=" + enc(username) + "&t=" + enc(token) + "&g=" + gameId + "&h=0");
            JSONArray userUnlocks = unlocksResp.optJSONArray("UserUnlocks");
            if (userUnlocks != null) {
                for (int i = 0; i < userUnlocks.length(); i++) {
                    unlockedIds.add(userUnlocks.optInt(i));
                }
            }

            JSONObject patchResp = getRequest("r=patch&u=" + enc(username) + "&t=" + enc(token) + "&g=" + gameId);
            JSONObject patchData = patchResp.optJSONObject("PatchData");
            if (patchData != null) {
                activeGameTitle = patchData.optString("Title", "Jogo #" + gameId);
                JSONArray arr = patchData.optJSONArray("Achievements");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject a = arr.optJSONObject(i);
                        if (a == null) continue;
                        int aid = a.optInt("ID", 0);
                        achievements.add(new Achievement(
                                aid,
                                a.optString("Title", "Conquista"),
                                a.optString("Description", ""),
                                a.optInt("Points", 0),
                                unlockedIds.contains(aid),
                                a.optString("BadgeName", "")
                        ));
                    }
                }
            }

            // Start active session in RetroAchievements
            postRequest("r=startsession&u=" + enc(username) + "&t=" + enc(token)
                    + "&g=" + gameId + "&m=" + enc(activeRomMd5));
        } catch (Exception ignored) {
        }
    }

    public void sendPing() {
        if (!isLoggedIn() || activeGameId <= 0) return;
        try {
            postRequest("r=ping&u=" + enc(username) + "&t=" + enc(token) + "&g=" + activeGameId);
        } catch (Exception ignored) {
        }
    }

    private JSONObject getRequest(String query) throws Exception {
        URL url = new URL(API_URL + "?" + query);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("User-Agent", "SuperNesDroid-XMB/1.0");
        return readJson(conn);
    }

    private JSONObject postRequest(String formBody) throws Exception {
        URL url = new URL(API_URL);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("User-Agent", "SuperNesDroid-XMB/1.0");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(formBody.getBytes(StandardCharsets.UTF_8));
        }
        return readJson(conn);
    }

    private JSONObject readJson(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        java.io.InputStream stream = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
        if (stream == null) {
            stream = conn.getInputStream();
        }
        StringBuilder sb = new StringBuilder();
        if (stream != null) {
            BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
        }
        conn.disconnect();
        String raw = sb.toString().trim();
        if (raw.isEmpty() || !raw.startsWith("{")) {
            throw new Exception("HTTP " + code + ": resposta inválida do servidor");
        }
        return new JSONObject(raw);
    }

    private static String enc(String v) throws Exception {
        return URLEncoder.encode(v == null ? "" : v, "UTF-8");
    }
}
