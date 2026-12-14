package com.bookworm.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.X509TrustManager;

final class DragonClient {
    private final String host, token;
    private final SSLContext tls;
    private static final String TOKEN = "[A-Za-z0-9_-]{43}";

    static final class Invite {
        final String host, pin, code;

        Invite(String value) {
            Uri uri = Uri.parse(value.trim());
            List<String> parts = uri.getPathSegments();
            if (!"bookworm".equals(uri.getScheme()) || !"pair".equals(uri.getAuthority())
                    || parts.size() != 3 || uri.getQuery() != null || uri.getFragment() != null
                    || !validHost(parts.get(0)) || !parts.get(1).matches("[0-9a-f]{64}")
                    || !parts.get(2).matches("[A-Za-z0-9_-]{22}")) {
                throw new IllegalArgumentException("Use the invitation from Bookworm’s Dragon Drop panel.");
            }
            host = parts.get(0);
            pin = parts.get(1);
            code = parts.get(2);
        }
    }

    private static boolean validHost(String host) {
        if (!host.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}:38647")) return false;
        String[] octets = host.substring(0, host.indexOf(':')).split("\\.");
        for (String octet : octets) {
            if (Integer.parseInt(octet) > 255 || (octet.length() > 1 && octet.charAt(0) == '0')) return false;
        }
        int first = Integer.parseInt(octets[0]), second = Integer.parseInt(octets[1]);
        return first == 10 || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168);
    }

    private DragonClient(String host, String pin, String token) throws Exception {
        if (!validHost(host) || !pin.matches("[0-9a-f]{64}")) throw new IOException("Invalid library address");
        this.host = host;
        this.token = token;
        byte[] expected = new byte[32];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (byte) Integer.parseInt(pin.substring(i * 2, i * 2 + 2), 16);
        }
        tls = SSLContext.getInstance("TLS");
        tls.init(null, new X509TrustManager[]{ new X509TrustManager() {
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Client certificates are not supported");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Library certificate missing");
                try {
                    chain[0].checkValidity();
                    byte[] actual = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if (!MessageDigest.isEqual(expected, actual)) throw new CertificateException("Wrong library certificate");
                } catch (java.security.GeneralSecurityException failed) {
                    throw new CertificateException("Library certificate could not be verified", failed);
                }
            }
        }}, null);
    }

    private static SharedPreferences storage(Context context) {
        return context.getSharedPreferences("dragon-drop", Context.MODE_PRIVATE);
    }

    static boolean paired(Context context) { return storage(context).contains("token"); }

    static void forget(Context context) {
        storage(context).edit().remove("host").remove("pin").remove("token").apply();
    }

    static DragonClient saved(Context context) throws Exception {
        SharedPreferences prefs = storage(context);
        return new DragonClient(prefs.getString("host", ""), prefs.getString("pin", ""), prefs.getString("token", ""));
    }

    static void pair(Context context, Invite invite, String name) throws Exception {
        JSONObject data = new JSONObject().put("name", name).put("code", invite.code);
        String token = new DragonClient(invite.host, invite.pin, "").json("/v1/pair", data).getString("token");
        if (!token.matches(TOKEN)) throw new IOException("The library returned an invalid pairing token");
        storage(context).edit().putString("host", invite.host).putString("pin", invite.pin).putString("token", token).apply();
    }

    private HttpsURLConnection request(String path, JSONObject body) throws Exception {
        HttpsURLConnection link = (HttpsURLConnection) new URL("https://" + host + path).openConnection(Proxy.NO_PROXY);
        link.setSSLSocketFactory(tls.getSocketFactory());
        // The pinned certificate identifies the library even when its LAN address changes.
        link.setHostnameVerifier((name, session) -> name.equals(host.substring(0, host.indexOf(':'))));
        link.setInstanceFollowRedirects(false);
        link.setConnectTimeout(3500);
        link.setReadTimeout(12000);
        if (!token.isEmpty()) link.setRequestProperty("Authorization", "Bearer " + token);
        try {
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                link.setRequestMethod("POST");
                link.setDoOutput(true);
                link.setRequestProperty("Content-Type", "application/json");
                link.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = link.getOutputStream()) { output.write(bytes); }
            }
            int status = link.getResponseCode();
            if (status == 401 || status == 403) throw new IOException("Pairing was refused. Ask Bookworm for a fresh invitation.");
            if (status != 200) throw new IOException("The library could not provide this item");
            return link;
        } catch (Exception failure) {
            link.disconnect();
            throw failure;
        }
    }

    private JSONObject json(String path, JSONObject body) throws Exception {
        HttpsURLConnection link = request(path, body);
        try (InputStream input = link.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int size;
            while ((size = input.read(buffer)) != -1) {
                if (output.size() + size > 1024 * 1024) throw new IOException("Library response is too large");
                output.write(buffer, 0, size);
            }
            return new JSONObject(output.toString("UTF-8"));
        } finally { link.disconnect(); }
    }

    JSONObject catalogue(String query, String series, int offset) throws Exception {
        return json("/v1/catalogue?q=" + Uri.encode(query) + "&series=" + Uri.encode(series) + "&offset=" + offset, null);
    }

    private static String bookPath(String id) throws IOException {
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new IOException("Invalid catalogue book ID");
        return "/v1/books/" + id;
    }

    Bitmap cover(String id) throws Exception {
        HttpsURLConnection link = request(bookPath(id) + "/cover", null);
        try (InputStream input = link.getInputStream()) {
            int length = link.getContentLength();
            if (length <= 0 || length > 512 * 1024) return null;
            byte[] bytes = new byte[length];
            new java.io.DataInputStream(input).readFully(bytes);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
            if (options.outWidth > 180 || options.outHeight > 260) return null;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } finally { link.disconnect(); }
    }

    EpubBook download(Context context, String id) throws Exception {
        HttpsURLConnection link = request(bookPath(id) + "/epub", null);
        EpubBook book;
        try (InputStream input = link.getInputStream()) {
            book = EpubParser.importBook(input, LibraryStore.root(context));
        } finally { link.disconnect(); }
        remember(context, book.id);
        return book;
    }

    private static synchronized void remember(Context context, String id) {
        if (!new java.io.File(LibraryStore.root(context), id).isDirectory()) return;
        LinkedHashSet<String> arrivals = new LinkedHashSet<>();
        arrivals.add(id);
        arrivals.addAll(recent(context));
        List<String> capped = new ArrayList<>(arrivals);
        storage(context).edit().putString("arrivals",
                android.text.TextUtils.join(",", capped.subList(0, Math.min(24, capped.size())))).apply();
    }

    static synchronized void removed(Context context, String id) {
        List<String> books = recent(context);
        if (books.remove(id)) storage(context).edit().putString("arrivals",
                android.text.TextUtils.join(",", books)).commit();
    }

    static List<String> recent(Context context) {
        List<String> ids = new ArrayList<>();
        for (String id : storage(context).getString("arrivals", "").split(",")) {
            if (id.matches("[0-9a-f]{64}")) ids.add(id);
        }
        return ids;
    }

    int receive(Context context) throws Exception {
        JSONArray inbox = json("/v1/inbox", null).getJSONArray("books");
        int received = 0;
        Exception failure = null;
        for (int i = 0; i < Math.min(20, inbox.length()); i++) {
            String id = inbox.getJSONObject(i).getString("id");
            try {
                download(context, id);
                received++;
                json(bookPath(id) + "/delivered", new JSONObject());
            } catch (Exception failed) {
                failure = failed;
            }
        }
        if (received == 0 && failure != null) throw failure;
        return received;
    }
}
