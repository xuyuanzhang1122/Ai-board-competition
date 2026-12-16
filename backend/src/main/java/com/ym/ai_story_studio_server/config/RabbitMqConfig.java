package com.ym.ai_story_studio_server.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 可靠投递与手动确认的编程式保底配置。
 *
 * <p>不依赖外部 {@code application.yml} 是否显式声明：
 * <ul>
 *   <li>{@link CachingConnectionFactory} 开启 {@code CORRELATED} publisher confirms 与 publisher returns，
 *       确保 {@link com.ym.ai_story_studio_server.mq.MQProducer} 等待 {@code CorrelationData} 确认不会永久阻塞；</li>
 *   <li>{@link RabbitTemplate} 开启 {@code mandatory=true}，路由失败时触发 return 回调；</li>
 *   <li>{@link SimpleRabbitListenerContainerFactory} 使用 {@link AcknowledgeMode#MANUAL}，
 *       避免消费者手动 {@code channel.basicAck} 后容器在默认 {@code AUTO} 模式下二次 ack 触发
 *       {@code PRECONDITION_FAILED - unknown delivery tag}。</li>
 * </ul>
 */
@Slf4j
@Configuration
public class RabbitMqConfig {

    @Bean
    public static BeanPostProcessor rabbitMqReliabilityPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                if (bean instanceof CachingConnectionFactory connectionFactory) {
                    connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
                    connectionFactory.setPublisherReturns(true);
                    log.info("Configured RabbitMQ CachingConnectionFactory: publisherConfirmType=CORRELATED, publisherReturns=true");
                } else if (bean instanceof RabbitTemplate rabbitTemplate) {
                    rabbitTemplate.setMandatory(true);
                    log.info("Configured RabbitMQ RabbitTemplate: mandatory=true");
                } else if (bean instanceof SimpleRabbitListenerContainerFactory containerFactory) {
                    containerFactory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
                    log.info("Configured RabbitMQ SimpleRabbitListenerContainerFactory: acknowledgeMode=MANUAL");
                }
                return bean;
            }
        };
    }
}
