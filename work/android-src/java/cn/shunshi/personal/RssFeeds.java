package cn.shunshi.personal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import org.json.JSONObject;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import javax.xml.parsers.SAXParserFactory;
import org.json.JSONArray;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

final class RssFeeds {
    private static final int MAX_BYTES = 512 * 1024;
    static final String[] DEFAULTS = {"https://www.solidot.org/index.rss", "https://www.ithome.com/rss/", "https://sspai.com/feed"};
    static void replaceCapsules(JSONObject capsules,JSONArray input)throws Exception {
        JSONArray batch=new JSONArray();
        LinkedHashSet<String> seen=new LinkedHashSet<>();
        for(int i=0;i<input.length()&&batch.length()<3;i++){
            JSONObject card=input.getJSONObject(i);
            String title=card.getString("title").trim(),summary=card.getString("summary");
            String key=java.text.Normalizer.normalize(title,java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{P}\\p{S}\\p{Z}\\s]+","");
            if(key.isEmpty()||!seen.add(key))continue;
            batch.put(new JSONObject().put("id",java.util.UUID.randomUUID().toString()).put("title",title)
                .put("summary",summary).put("type","文字短卡"));
        }
        if(batch.length()==0)throw new IllegalArgumentException("这批胶囊没有可用标题");
        capsules.put("items",batch);
    }

    static String windowDay(JSONObject state,long stamp,ZoneId zone) throws Exception {
        if(!"normal".equals(state.getJSONObject("meta").optString("mode")))return "";
        String window=state.getJSONObject("capsules").optString("auto_window");
        if(!window.matches("[0-9]{2}:[0-9]{2}–[0-9]{2}:[0-9]{2}"))return "";
        LocalTime start=LocalTime.parse(window.substring(0,5));
        java.time.ZonedDateTime local=Instant.ofEpochMilli(stamp).atZone(zone);
        LocalDate date=local.toLocalDate();
        long from=date.atTime(start).atZone(zone).toInstant().toEpochMilli();
        if(stamp<from){date=date.minusDays(1);from=date.atTime(start).atZone(zone).toInstant().toEpochMilli();}
        return stamp-from<30*LocalMlEngine.MIN?date.toString():"";
    }

    static JSONArray sources(JSONArray input) throws Exception {
        if(input==null)return new JSONArray(DEFAULTS);
        if(input.length()>6)throw new IllegalArgumentException("最多可添加 6 个 RSS 源");
        LinkedHashSet<String> result=new LinkedHashSet<>();
        for(int i=0;i<input.length();i++){
            String text=input.getString(i).trim();
            if(text.isEmpty())continue;
            URI address=URI.create(text);
            if(text.length()>500||!"https".equalsIgnoreCase(address.getScheme())||address.getHost()==null
                ||address.getUserInfo()!=null||address.getFragment()!=null)
                throw new IllegalArgumentException("RSS 源须为有效的 HTTPS 地址");
            result.add(text);
        }
        return new JSONArray(result);
    }

    static JSONArray topics(JSONArray input,boolean strict)throws Exception{
        JSONArray result=new JSONArray();
        if(input==null)return result;
        if(strict&&input.length()>12)throw new IllegalArgumentException("最多可保存 12 个兴趣标签");
        LinkedHashSet<String> seen=new LinkedHashSet<>();
        for(int i=0;i<input.length()&&result.length()<12;i++){
            Object value=input.opt(i);
            String text=value instanceof String?((String)value).trim():"";
            if(text.isEmpty()||text.codePointCount(0,text.length())>30){
                if(strict)throw new IllegalArgumentException("每个兴趣标签须为 1–30 个字");
                continue;
            }
            if(seen.add(text.toLowerCase(Locale.ROOT)))result.put(text);
        }
        return result;
    }

    static String latest(JSONArray configured,JSONArray topics) throws Exception {
        JSONArray urls=sources(configured);
        boolean targeted=topics!=null&&topics.length()>0;
        List<Entry> entries=new ArrayList<>();
        for(int i=0;i<urls.length();i++){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            try{
                List<Entry> items=fetch(urls.getString(i));
                entries.addAll(targeted?items:items.subList(0,Math.min(4,items.size())));
            }catch(Exception unavailable){/* A single unavailable feed should not block the others. */}
        }
        if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        if(entries.isEmpty())throw new IllegalArgumentException("RSS 暂无可用内容，可调整订阅源或手动粘贴材料。");
        return material(entries,topics);
    }
    static String material(JSONArray topics,byte[]... feeds)throws Exception{
        List<Entry> entries=new ArrayList<>();
        for(byte[] feed:feeds)entries.addAll(parseEntries(feed));
        return material(entries,topics);
    }
    private static String material(List<Entry> entries,JSONArray topics)throws Exception{
        JSONArray tags=topics(topics,false);
        if(tags.length()>0){
            List<String> terms=new ArrayList<>();
            for(int i=0;i<tags.length();i++)terms.add(tags.getString(i).toLowerCase(Locale.ROOT));
            entries.sort(Comparator.comparingLong((Entry item)->item.timestamp).reversed());
            java.util.Map<Entry,Integer> scores=new java.util.IdentityHashMap<>();
            for(Entry item:entries){
                String text=item.text.toLowerCase(Locale.ROOT);
                int score=0;
                for(String term:terms)if(text.contains(term))score++;
                scores.put(item,score);
            }
            entries.sort(Comparator.comparingInt((Entry item)->scores.get(item)).reversed());
        }
        StringBuilder result=new StringBuilder();
        for(Entry entry:entries){
            if(result.length()+entry.text.length()+1>11500)continue;
            result.append(entry.text).append('\n');
        }
        return result.toString();
    }

    private static List<Entry> fetch(String address)throws Exception {
        HttpsURLConnection connection=(HttpsURLConnection)URI.create(address).toURL().openConnection();
        try{
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3800);
            connection.setReadTimeout(3800);
            connection.setRequestProperty("Accept","application/rss+xml, application/atom+xml, application/xml, text/xml");
            connection.setRequestProperty("User-Agent","Shunshi/3.2");
            if(connection.getResponseCode()!=200||connection.getContentLength()>MAX_BYTES)throw new SAXException("Feed unavailable");
            try(InputStream input=connection.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];
                long limit=System.nanoTime()+6000000000L;
                int read;
                while((read=input.read(buffer))!=-1){
                    if(bytes.size()+read>MAX_BYTES||System.nanoTime()>limit||Thread.currentThread().isInterrupted())
                        throw new SAXException("Feed over limit");
                    bytes.write(buffer,0,read);
                }
                return parseEntries(bytes.toByteArray());
            }
        }finally{connection.disconnect();}
    }

    static List<String> parse(byte[] bytes)throws Exception {
        List<Entry> entries=parseEntries(bytes);
        List<String> latest=new ArrayList<>();
        for(int i=0;i<Math.min(4,entries.size());i++)latest.add(entries.get(i).text);
        return latest;
    }
    private static List<Entry> parseEntries(byte[] bytes)throws Exception {
        if(bytes.length>MAX_BYTES)throw new SAXException("Feed over limit");
        String xml=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        if(xml.indexOf(0)>=0||xml.toUpperCase(Locale.ROOT).contains("<!DOCTYPE"))throw new SAXException("Feed DTD is disabled");
        SAXParserFactory factory=SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        List<Entry> entries=new ArrayList<>();
        factory.newSAXParser().parse(new InputSource(new ByteArrayInputStream(bytes)),new DefaultHandler(){
            int depth, item, field;
            String kind="",title="",summary="",fallback="",stamp="";
            final StringBuilder value=new StringBuilder();
            @Override public void startElement(String uri,String name,String qualified,Attributes attrs){
                depth++;
                if(item==0&&("item".equals(name)||"entry".equals(name))) {
                    item=depth;title="";summary="";fallback="";stamp="";
                }else if(item>0&&depth==item+1&&name.matches("title|summary|description|content|encoded|pubDate|published|updated")){
                    field=depth;kind=name;value.setLength(0);
                }
            }
            @Override public void characters(char[] text,int start,int count){
                if(field>0&&value.length()<8000)value.append(text,start,Math.min(count,8000-value.length()));
            }
            @Override public void endElement(String uri,String name,String qualified){
                if(depth==field){
                    String plain=plain(value.toString(),"title".equals(kind)?140:550);
                    if("title".equals(kind))title=plain;
                    else if("summary".equals(kind)||"description".equals(kind))summary=plain;
                    else if(kind.matches("pubDate|published|updated")){if(stamp.isEmpty()||!"updated".equals(kind))stamp=plain;}
                    else fallback=plain;
                    field=0;
                }
                if(depth==item){
                    if(!title.isEmpty()&&entries.size()<250)
                        entries.add(new Entry(title+(summary.isEmpty()&&fallback.isEmpty()?"":" — "+(summary.isEmpty()?fallback:summary)),
                            feedTime(stamp)));
                    item=0;
                }
                depth--;
            }
        });
        entries.sort(Comparator.comparingLong((Entry item)->item.timestamp).reversed());
        return entries;
    }

    private static final class Entry {
        final String text;
        final long timestamp;
        Entry(String text,long timestamp){this.text=text;this.timestamp=timestamp;}
    }

    private static long feedTime(String stamp) {
        try{return Instant.parse(stamp).toEpochMilli();}catch(java.time.DateTimeException ignored){}
        try{return ZonedDateTime.parse(stamp,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();}
        catch(java.time.DateTimeException ignored){return Long.MIN_VALUE;}
    }

    private static String plain(String value,int max){
        String text=value.replaceAll("(?is)<(script|style)\\b[^>]*>.*?</\\1\\s*>"," ")
            .replaceAll("<[^>]*>"," ").replace("&nbsp;"," ").replace("&quot;","\"")
            .replace("&amp;","&").replaceAll("\\s+"," ").trim();
        return text.substring(0,Math.min(text.length(),max));
    }

    private RssFeeds(){}
}
