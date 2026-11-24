package com.pda.monitor.ingest.config;

import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

/**
 * 证据包对象键按规格整体编码为单个路径段（RFC 3986），键内的“/”会编码为 %2F。
 * Tomcat 默认拒绝含编码斜杠的请求，这里改为原样放行，由 ObjectKeyResolver 自行解码。
 */
@Component
public class EncodedSlashConfig implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {

    @Override
    public void customize(TomcatServletWebServerFactory factory) {
        factory.addConnectorCustomizers(connector -> connector.setEncodedSolidusHandling("passthrough"));
    }
}
