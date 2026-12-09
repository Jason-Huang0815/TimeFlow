package cn.shunshi.personal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Serves the bundled page and its illustration slots from the app-owned origin. */
public final class LocalPage {
    public static final String URL="https://appassets.androidplatform.net/assets/index.html";
    private static final String IMAGE_PREFIX="https://appassets.androidplatform.net/assets/";
    private static final java.util.regex.Pattern IMAGE = java.util.regex.Pattern.compile(
        "img/[A-Za-z0-9][A-Za-z0-9_-]{0,119}\\.(png|jpg|webp|svg)");
    public interface Assets { InputStream open(String name) throws IOException; }
    public static final class Response {
        public final int code;
        public final String reason, mime;
        public final InputStream body;
        Response(int code,String reason,String mime,InputStream body){this.code=code;this.reason=reason;this.mime=mime;this.body=body;}
    }
    public static boolean isTrusted(String url){return URL.equals(url);}
    public static Response respond(String url,String method,Assets assets){
        boolean page = isTrusted(url);
        String path = url != null && url.startsWith(IMAGE_PREFIX) ? url.substring(IMAGE_PREFIX.length()) : "";
        java.util.regex.Matcher image = IMAGE.matcher(path);
        if (!page && !image.matches()) return error(403,"Forbidden","This address is not part of the app.");
        if (!"GET".equals(method)) return error(405,"Method Not Allowed","Only local reads are supported.");
        try {
            String mime = page ? "text/html" : "jpg".equals(image.group(1)) ? "image/jpeg"
                : "svg".equals(image.group(1)) ? "image/svg+xml" : "image/" + image.group(1);
            return new Response(200,"OK",mime,assets.open(page ? "index.html" : path));
        } catch (IOException missing) {
            return page ? error(500,"Local Page Unavailable","The bundled page could not be opened.")
                : error(404,"Not Found","This illustration is not bundled.");
        }
    }
    private static Response error(int code,String reason,String text){return new Response(code,reason,"text/plain",new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));}
    private LocalPage(){}
}
