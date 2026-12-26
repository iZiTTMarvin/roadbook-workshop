package com.nmu.tripassistant.amap;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "trip.amap")
public class AmapProperties {

    private String webKey = "";
    private String jsKey = "";
    private String jsSecurityCode = "";
    private int qps = 8;
    private int cacheTtlSeconds = 21600;

    public boolean realEnabled() {
        return webKey != null && !webKey.isBlank();
    }

    public String getWebKey() { return webKey; }
    public void setWebKey(String webKey) { this.webKey = webKey; }
    public String getJsKey() { return jsKey; }
    public void setJsKey(String jsKey) { this.jsKey = jsKey; }
    public String getJsSecurityCode() { return jsSecurityCode; }
    public void setJsSecurityCode(String jsSecurityCode) { this.jsSecurityCode = jsSecurityCode; }
    public int getQps() { return qps; }
    public void setQps(int qps) { this.qps = qps; }
    public int getCacheTtlSeconds() { return cacheTtlSeconds; }
    public void setCacheTtlSeconds(int cacheTtlSeconds) { this.cacheTtlSeconds = cacheTtlSeconds; }
}
