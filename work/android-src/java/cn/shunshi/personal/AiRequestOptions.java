package cn.shunshi.personal;

/** Explicit compatibility choices; no hidden request retries or model substitution. */
public final class AiRequestOptions {
    public final boolean jsonMode;
    public final String tokenMode,thinkingMode;
    public AiRequestOptions(boolean jsonMode,String tokenMode,String thinkingMode){
        if(!("auto".equals(tokenMode)||"max_tokens".equals(tokenMode)||"max_completion_tokens".equals(tokenMode)||"none".equals(tokenMode)))throw new IllegalArgumentException("请选择有效的长度参数");
        if(!("auto".equals(thinkingMode)||"default".equals(thinkingMode)||"off".equals(thinkingMode)))throw new IllegalArgumentException("请选择有效的思考参数");
        this.jsonMode=jsonMode;this.tokenMode=tokenMode;this.thinkingMode=thinkingMode;
    }
    public static AiRequestOptions defaults(String base){return new AiRequestOptions(BailianEndpoint.isBailian(base),"auto","auto");}
    public String tokenParameter(String base){return "auto".equals(tokenMode)?(BailianEndpoint.isOpenAi(base)?"max_completion_tokens":"max_tokens"):tokenMode;}
    public boolean disableThinking(String base,String model){
        if("off".equals(thinkingMode))return true;
        return "auto".equals(thinkingMode)&&BailianEndpoint.isBailian(base)&&(model.startsWith("deepseek-v4")||model.equals("qwen-plus")||model.equals("qwen-flash")||model.equals("qwen-turbo")||model.startsWith("qwen3.5")||model.startsWith("qwen3.6"));
    }
}
