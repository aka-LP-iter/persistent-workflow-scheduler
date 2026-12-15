package com.kjhaveri.scheduler.api;

import org.apache.catalina.Container;
import org.apache.catalina.Lifecycle;
import org.apache.catalina.Service;
import org.apache.catalina.Valve;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.valves.ErrorReportValve;
import org.springframework.boot.tomcat.TomcatServerCustomizer;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.config.annotation.ContentNegotiationConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Answers in JSON whatever the {@code Accept} header says (D-047). Otherwise an error body that
 * cannot be written as, say, XML would turn a 400 or 404 into a 500. Also puts the standard body on errors the
 * servlet container raises before Spring runs (D-070).
 */
@Configuration
class WebConfig implements WebMvcConfigurer {

    @Override
    public void configureContentNegotiation(ContentNegotiationConfigurer configurer) {
        configurer.ignoreAcceptHeader(true).defaultContentType(MediaType.APPLICATION_JSON);
    }

    /**
     * Installs {@link ContainerErrorReportValve} on every host in place of Tomcat's HTML error page (D-070). Done as
     * the host starts, when every customizer has run: Boot adds an {@code ErrorReportValve} of its own from a context
     * customizer, and an inner one would write its page and commit the response before ours could answer. With our
     * class named as the host's error valve, the host adds no other.
     */
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> containerErrorReport() {
        return factory -> factory.addServerCustomizers((TomcatServerCustomizer) server -> {
            for (Service service : server.findServices()) {
                for (Container child : service.getContainer().findChildren()) {
                    if (child instanceof StandardHost host) {
                        host.addLifecycleListener(event -> {
                            if (Lifecycle.BEFORE_START_EVENT.equals(event.getType())) {
                                useContainerErrorReportValve(host);
                            }
                        });
                    }
                }
            }
        });
    }

    private static void useContainerErrorReportValve(StandardHost host) {
        for (Valve valve : host.getPipeline().getValves()) {
            if (valve instanceof ErrorReportValve) {
                host.getPipeline().removeValve(valve);
            }
        }
        host.setErrorReportValveClass(ContainerErrorReportValve.class.getName());
        host.getPipeline().addValve(new ContainerErrorReportValve());
    }
}
