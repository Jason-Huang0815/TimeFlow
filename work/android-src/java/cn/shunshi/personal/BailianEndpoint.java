package cn.shunshi.personal;
import java.net.URI;
import java.util.Locale;

public final class BailianEndpoint {
    // Historical class name retained; validation now supports custom Chat Completions services.
    public static final String DEFAULT_BASE="https://dashscope.aliyuncs.com/compatible-mode/v1";
    public static final String DEFAULT_MODEL="deepseek-v4.1-flash";
    public static String normalize(String raw){
        try{
            URI uri=new URI(raw.trim());String host=uri.getHost();
            if(!"https".equalsIgnoreCase(uri.getScheme())||host==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null||uri.getPort()==0||uri.getPort()>65535)throw new Exception();
            host=host.toLowerCase(Locale.ROOT);
            String path=uri.normalize().getRawPath();while(path.endsWith("/"))path=path.substring(0,path.length()-1);
            if(path.endsWith("/chat/completions"))path=path.substring(0,path.length()-17);
            if(path.endsWith("/chat/completions")||path.endsWith("/responses")||path.endsWith("/messages"))throw new Exception();
            String port=uri.getPort()==-1||uri.getPort()==443?"":":"+uri.getPort();
            return "https://"+host+port+path;
        }catch(Exception e){throw new IllegalArgumentException("请填写 HTTPS 的 Chat Completions 接口基础地址（可含 /v1），或完整的 /chat/completions 地址；不要带账号、查询参数或 #。Responses 和 Messages 接口暂不支持。");}
    }
    public static String model(String raw){String model=raw==null?"":raw.trim();if(!model.matches("[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,199}"))throw new IllegalArgumentException("请填写服务商提供的完整模型 ID，注意大小写，不要填写展示名称或空格。");return model;}
    public static void validateKey(String raw){if(raw==null||raw.length()>4096||!raw.matches("[A-Za-z0-9._~+/-]+=*"))throw new IllegalArgumentException("请粘贴该接口对应的 API Key，不要附带 Bearer、引号、空格或换行。");}
    public static boolean isBailian(String base){
        String host=URI.create(normalize(base)).getHost();
        return host.equals("dashscope.aliyuncs.com")||host.equals("dashscope-intl.aliyuncs.com")||host.equals("dashscope-us.aliyuncs.com")||host.matches("[a-z0-9][a-z0-9-]*\\.(cn-beijing|ap-southeast-1|us-east-1|ap-northeast-1|cn-hongkong|eu-central-1)\\.maas\\.aliyuncs\\.com");
    }
    public static boolean isOpenAi(String base){return "api.openai.com".equals(URI.create(normalize(base)).getHost());}
    public static void requireFreshKey(String oldBase,String newBase,String enteredKey){
        if(!normalize(oldBase).equals(normalize(newBase))&&(enteredKey==null||enteredKey.trim().isEmpty()))throw new IllegalArgumentException("接口地址已更换，请重新填写对应的 API Key；旧 Key 不会自动发送到新地址。");
    }
    private BailianEndpoint(){}
}
