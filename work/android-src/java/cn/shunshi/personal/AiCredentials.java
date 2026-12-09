package cn.shunshi.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

public final class AiCredentials {
    private static final String ALIAS="shunshi-bailian-v1";
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("bailian-config",Context.MODE_PRIVATE);}
    private static SecretKey encryptionKey(boolean create)throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        if(!create)throw new Exception("请重新填写 API Key");
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());return generator.generateKey();
    }
    static final class Connection {
        final String base,model,key;
        final AiRequestOptions options;
        Connection(String base,String model,String key,AiRequestOptions options){
            this.base=base;this.model=model;this.key=key;this.options=options;
        }
    }
    static synchronized Connection connection(Context context)throws Exception{
        return connection(context,active(context));
    }
    static synchronized Connection connection(Context context,int slot)throws Exception{
        return new Connection(base(context,slot),model(context,slot),key(context,slot),options(context,slot));
    }
    static int active(Context c){return prefs(c).getInt("activeProfile",0);}
    static boolean configured(Context c,int slot){return !prefs(c).getString(AiProfiles.name(slot,"encryptedKey"),"").isEmpty();}
    static synchronized String key(Context c)throws Exception{return key(c,active(c));}
    private static String key(Context c,int slot)throws Exception{
        String encrypted=prefs(c).getString(AiProfiles.name(slot,"encryptedKey"),"");
        if(encrypted.isEmpty())throw new IllegalArgumentException("请先配置 API Key");
        String[] parts=encrypted.split("\\.");if(parts.length!=2)throw new Exception("请重新填写 API Key");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,encryptionKey(false),new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.UTF_8);
    }
    static synchronized void save(Context c,int slot,String base,String model,String enteredKey,AiRequestOptions options)throws Exception{
        base=BailianEndpoint.normalize(base);model=BailianEndpoint.model(model);
        BailianEndpoint.requireFreshKey(base(c,slot),base,enteredKey);
        String secret=enteredKey.trim().isEmpty()?key(c,slot):enteredKey.trim();BailianEndpoint.validateKey(secret);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,encryptionKey(true));
        String encoded=Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+"."+Base64.encodeToString(cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
        SharedPreferences.Editor edit=selection(c,slot)
            .putString(AiProfiles.name(slot,"base"),base).putString(AiProfiles.name(slot,"model"),model)
            .putBoolean(AiProfiles.name(slot,"jsonMode"),options.jsonMode).putString(AiProfiles.name(slot,"tokenMode"),options.tokenMode)
            .putString(AiProfiles.name(slot,"thinkingMode"),options.thinkingMode).putString(AiProfiles.name(slot,"encryptedKey"),encoded);
        if(!edit.commit())throw new Exception("配置保存失败，请重试");
    }
    private static SharedPreferences.Editor selection(Context c,int slot){
        return prefs(c).edit().putInt("activeProfile",slot).putLong("configVersion",prefs(c).getLong("configVersion",0)+1);
    }
    static synchronized void activate(Context c,int slot)throws Exception{
        key(c,slot);
        if(!selection(c,slot).commit())throw new IllegalArgumentException("切换失败");
    }
    static String base(Context c){return base(c,active(c));}
    static String base(Context c,int slot){return prefs(c).getString(AiProfiles.name(slot,"base"),BailianEndpoint.DEFAULT_BASE);}
    static String model(Context c){return model(c,active(c));}
    static String model(Context c,int slot){return prefs(c).getString(AiProfiles.name(slot,"model"),BailianEndpoint.DEFAULT_MODEL);}
    static AiRequestOptions options(Context c){return options(c,active(c));}
    static AiRequestOptions options(Context c,int slot){
        SharedPreferences p=prefs(c);AiRequestOptions defaults=AiRequestOptions.defaults(base(c,slot));
        return new AiRequestOptions(p.getBoolean(AiProfiles.name(slot,"jsonMode"),defaults.jsonMode),
            p.getString(AiProfiles.name(slot,"tokenMode"),"auto"),p.getString(AiProfiles.name(slot,"thinkingMode"),"auto"));
    }
    static synchronized void clear(Context c,int slot){
        prefs(c).edit().remove(AiProfiles.name(slot,"encryptedKey"))
            .putLong("configVersion",prefs(c).getLong("configVersion",0)+1).apply();
    }
    static synchronized void saveMapKey(Context c,String value)throws Exception{
        if(value.isEmpty()){prefs(c).edit().remove("mapKey").commit();return;}
        if(!value.matches("[A-Za-z0-9]{8,128}"))throw new IllegalArgumentException("请输入高德 Web 服务 Key");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,encryptionKey(true));
        String encrypted=Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+"."+Base64.encodeToString(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
        if(!prefs(c).edit().putString("mapKey",encrypted).commit())throw new IllegalArgumentException("高德 Key 保存失败");
    }
    static synchronized String mapKey(Context c)throws Exception{
        String[] stored=prefs(c).getString("mapKey","").split("\\.");
        if(stored.length!=2)return "";
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,encryptionKey(false),new GCMParameterSpec(128,Base64.decode(stored[0],Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(stored[1],Base64.NO_WRAP)),StandardCharsets.UTF_8);
    }
    static synchronized java.util.List<String> diagnosticSecrets(Context context){
        java.util.List<String> secrets=new java.util.ArrayList<>();
        for(int slot=0;slot<AiProfiles.LIMIT;slot++){
            try{if(configured(context,slot))secrets.add(key(context,slot));}catch(Exception unavailable){}
        }
        try{String map=mapKey(context);if(!map.isEmpty())secrets.add(map);}catch(Exception unavailable){}
        return secrets;
    }
    static JSONObject status(Context c){
        JSONObject value=new JSONObject();
        try{
            int active=active(c);
            boolean configured;
            try{configured=!key(c).isEmpty();}catch(Exception e){configured=false;}
            org.json.JSONArray profiles=new org.json.JSONArray();
            for(int slot=0;slot<AiProfiles.LIMIT;slot++)
                if(configured(c,slot)&&(slot!=active||configured))
                    profiles.put(new JSONObject().put("slot",slot).put("model",model(c,slot)));
            value.put("configured",configured).put("base",base(c)).put("model",model(c))
                .put("active_slot",active).put("image_profiles",profiles)
                .put("remember",prefs(c).getBoolean("remember",false)).put("configVersion",prefs(c).getLong("configVersion",0));
        }catch(Exception ignored){}
        return value;
    }
    private AiCredentials(){}
}
