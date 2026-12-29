package app.maltese.yuki.runtime.config;

import app.maltese.yuki.execution.search.TavilySearchTool;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "yuki.tavily")
public class YukiTavilyProperties {

    private String apiKey = "";
    private String endpoint = TavilySearchTool.DEFAULT_ENDPOINT;

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }
}
