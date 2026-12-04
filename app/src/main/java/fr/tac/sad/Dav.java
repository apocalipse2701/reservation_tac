package fr.tac.sad;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Requête WebDAV brute (n'importe quelle méthode : PROPFIND, PUT, DELETE…), pour les diagnostics. */
final class Dav {
    static final class Resp {
        int code;
        String body = "";
    }

    static Resp request(Context c, URL u, String method, String user, String pwd, String depth, byte[] body) throws Exception {
        if (body == null) body = new byte[0];
        String auth = Base64.encodeToString((user + ":" + pwd).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        String path = u.getRawPath().isEmpty() ? "/" : u.getRawPath();
        int port = u.getPort() > 0 ? u.getPort() : 443;
        StringBuilder req = new StringBuilder(method + " " + path + " HTTP/1.0\r\nHost: " + u.getHost() + (port == 443 ? "" : ":" + port)
                + "\r\nAuthorization: Basic " + auth + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n");
        if (depth != null) req.append("Depth: ").append(depth).append("\r\n");
        if (body.length > 0) req.append("Content-Type: ").append(method.equals("PROPFIND") ? "application/xml; charset=utf-8" : "text/plain; charset=utf-8").append("\r\n");
        req.append("\r\n");
        String raw;
        try (javax.net.ssl.SSLSocket so = Tls.socket(c, u)) {
            OutputStream out = so.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.UTF_8));
            out.write(body);
            out.flush();
            InputStream in = so.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && b.size() < 2 * 1024 * 1024) b.write(buf, 0, n);
            raw = new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
        Resp r = new Resp();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^HTTP/\\d(?:\\.\\d)? (\\d{3})").matcher(raw);
        r.code = m.find() ? Integer.parseInt(m.group(1)) : -1;
        int i = raw.indexOf("\r\n\r\n");
        r.body = i >= 0 ? raw.substring(i + 4) : "";
        return r;
    }

    /** Noms visibles sous un dossier (PROPFIND Depth 1), ou null si refusé. */
    static List<String> list(Context c, URL dir, String user, String pwd, int[] status) throws Exception {
        byte[] b = "<?xml version=\"1.0\" encoding=\"utf-8\"?><propfind xmlns=\"DAV:\"><prop><resourcetype/></prop></propfind>".getBytes(StandardCharsets.UTF_8);
        Resp r = request(c, dir, "PROPFIND", user, pwd, "1", b);
        if (status != null) status[0] = r.code;
        if (r.code != 207) return null;
        String path = java.net.URLDecoder.decode(dir.getRawPath().replace("+", "%2B"), "UTF-8");
        if (!path.endsWith("/")) path += "/";
        List<String> names = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<(?:[A-Za-z0-9]+:)?href>([^<]*)</(?:[A-Za-z0-9]+:)?href>").matcher(r.body);
        while (m.find()) {
            String href = m.group(1).trim();
            try {
                href = new URL(dir, href).getRawPath();
            } catch (Exception ignored) {
            }
            href = java.net.URLDecoder.decode(href.replace("+", "%2B"), "UTF-8");
            String rel = href.startsWith(path) ? href.substring(path.length()) : href.equals(path.replaceAll("/$", "")) ? "" : href;
            rel = rel.replaceAll("^/+|/+$", "");
            if (!rel.isEmpty() && !rel.contains("/") && !names.contains(rel)) names.add(rel);
        }
        return names;
    }
}
