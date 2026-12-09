import cn.shunshi.personal.LocalPage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

public class LocalPageTest {
    static void check(boolean good,String message){if(!good)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        byte[] html=Files.readAllBytes(Paths.get(args[0]));AtomicInteger reads=new AtomicInteger();
        LocalPage.Assets assets=name->{check("index.html".equals(name),"Only the bundled index may be read");reads.incrementAndGet();return new ByteArrayInputStream(html);};
        LocalPage.Response response=LocalPage.respond(LocalPage.URL,"GET",assets);
        check(response.code==200,"App entry must return HTTP 200, not the previous blanket 403");
        check(response.mime.equals("text/html"),"App entry must be HTML");
        java.io.ByteArrayOutputStream actual=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
        while((n=response.body.read(buffer))!=-1)actual.write(buffer,0,n);response.body.close();
        check(java.util.Arrays.equals(html,actual.toByteArray()),"Serve the complete actual bundled HTML without base64/data conversion");
        String text=new String(actual.toByteArray(),StandardCharsets.UTF_8);
        check(text.contains("ShunshiAndroid.loadState()")&&text.contains("Content-Security-Policy"),"Native bridge and CSP remain present");
        check(text.contains("checkoutCard")&&text.contains("campus-map")&&text.contains("connect-src 'none'"),"v3 UI is bundled and WebView networking remains blocked");
        check(!java.util.regex.Pattern.compile("(?i)<select\\b|type\\s*=\\s*[\"'](?:date|datetime-local|time)[\"']").matcher(text).find(),
            "All task and alarm dates/times use custom controls");
        String[] blocked={"https://example.com/","https://appassets.androidplatform.net.evil/assets/index.html","http://appassets.androidplatform.net/assets/index.html","file:///sdcard/index.html","content://files/a.html","data:text/html;base64,PGgxPnRlc3Q8L2gxPg==","https://appassets.androidplatform.net/assets/../secret","https://appassets.androidplatform.net/assets/index.html?other"};
        for(String url:blocked){check(!LocalPage.isTrusted(url),"Untrusted navigation must stay blocked");check(LocalPage.respond(url,"GET",assets).code==403,"Untrusted resource must stay blocked");}
        check(LocalPage.respond(LocalPage.URL,"POST",assets).code==405,"POST must not read bundled files");
        check(reads.get()==1,"Rejected requests must not touch app assets");
        String seed="https://appassets.androidplatform.net/assets/seed_state.json";
        check(!LocalPage.isTrusted(seed)&&LocalPage.respond(seed,"GET",assets).code==403,"Bundled personal seed stays outside WebView asset access");
        check(LocalPage.respond(LocalPage.URL,"GET",name->{throw new IOException("missing");}).code==500,"Missing local content must be explicit");
        String prefix="https://appassets.androidplatform.net/assets/img/";
        String[] formats={"png","jpg","webp","svg"}, mimes={"image/png","image/jpeg","image/webp","image/svg+xml"};
        for(int i=0;i<formats.length;i++){
            String name="Hero_2-test."+formats[i];
            LocalPage.Response asset=LocalPage.respond(prefix+name,"GET",path->{
                check(path.equals("img/"+name),"Only the exact filename is read");return new ByteArrayInputStream(new byte[]{65});});
            check(!LocalPage.isTrusted(prefix+name),"Images are resources only, never trusted navigation");
            check(asset.code==200&&asset.mime.equals(mimes[i])&&asset.body.read()==65,"Expected MIME and bytes for "+name);
            asset.body.close();
        }
        for(String name:new String[]{"../index.html","../hero.webp","%2e%2e%2fhero.webp","hero.webp?x=1","hero.svg#x","nested/hero.svg",
            "hero%2f.webp","hero\\test.png","hero.html",".hidden.png","hero.webp/","%68ero.webp","hero.webp%00","a..png","hero.jpeg"}){
            check(LocalPage.respond(prefix+name,"GET",path->{throw new AssertionError("Unsafe resource read");}).code==403,"Reject "+name);
        }
        check(LocalPage.respond(prefix+"hero.webp","POST",assets).code==405,"Image method restricted");
        check(LocalPage.respond(prefix+"morning.webp","GET",path->{throw new IOException("missing");}).code==404,"Missing slot supports fallback");
        System.out.println("PASS bundled HTML, four image MIME types, blocked paths and methods, missing-slot fallback");
    }
}
