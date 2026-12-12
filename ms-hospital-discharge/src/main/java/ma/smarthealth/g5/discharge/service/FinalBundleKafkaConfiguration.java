package ma.smarthealth.g5.discharge.service;

import ma.smarthealth.g5.discharge.config.DischargeProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Creates only the G5-owned final Bundle topic when the opt-in producer is enabled. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "discharge.kafka.enabled", havingValue = "true")
public class FinalBundleKafkaConfiguration {
    @Bean
    NewTopic finalizedDischargeBundlesTopic(DischargeProperties properties) {
        var kafka = properties.getKafka();
        return TopicBuilder.name(kafka.getFinalBundleTopic())
                .partitions(kafka.getFinalBundlePartitions())
                .replicas(kafka.getFinalBundleReplicas())
                .build();
    }
}
