package cn.shunshi.personal;

final class AiProfiles {
    static final int LIMIT=3;
    static final String[] PROVIDERS={"自定义 OpenAI 兼容接口","阿里云百炼","DeepSeek 官方","硅基流动 (SiliconFlow)","智谱 GLM","Kimi (Moonshot)","OpenAI 官方"};
    static final String[] BASES={"",BailianEndpoint.DEFAULT_BASE,"https://api.deepseek.com","https://api.siliconflow.cn/v1",
        "https://open.bigmodel.cn/api/paas/v4","https://api.moonshot.cn/v1","https://api.openai.com/v1"};
    static final String[] MODELS={"",BailianEndpoint.DEFAULT_MODEL,"deepseek-flash","Qwen/Qwen3-8B","glm-4.7-flash","kimi-k3.1-pro","gpt-5.4-mini"};
    static String name(int slot,String key){
        if(slot<0||slot>=LIMIT)throw new IllegalArgumentException("最多保存 3 套方案");
        return slot==0?key:"profile_"+slot+"_"+key;
    }
    private AiProfiles(){}
}
