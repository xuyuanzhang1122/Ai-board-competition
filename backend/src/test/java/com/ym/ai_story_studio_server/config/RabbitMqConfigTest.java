package com.ym.ai_story_studio_server.config;

import com.ym.ai_story_studio_server.mq.ImagePollConsumer;
import com.ym.ai_story_studio_server.mq.MQConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RabbitMqConfigTest {

    private final BeanPostProcessor postProcessor = RabbitMqConfig.rabbitMqReliabilityPostProcessor();

    @Test
    void enablesCorrelatedPublisherConfirmsAndReturnsOnConnectionFactory() {
        CachingConnectionFactory factory = new CachingConnectionFactory("localhost", 5672);
        assertThat(factory.isPublisherConfirms()).isFalse();
        assertThat(factory.isPublisherReturns()).isFalse();

        postProcessor.postProcessAfterInitialization(factory, "rabbitConnectionFactory");

        assertThat(factory.isPublisherConfirms()).isTrue();
        assertThat(ReflectionTestUtils.getField(factory, "confirmType"))
                .isEqualTo(CachingConnectionFactory.ConfirmType.CORRELATED);
        assertThat(factory.isPublisherReturns()).isTrue();
    }

    @Test
    void enablesMandatoryOnRabbitTemplate() {
        RabbitTemplate template = new RabbitTemplate(new CachingConnectionFactory("localhost", 5672));

        postProcessor.postProcessAfterInitialization(template, "rabbitTemplate");

        org.springframework.expression.Expression mandatoryExpression =
                (org.springframework.expression.Expression) ReflectionTestUtils.getField(template, "mandatoryExpression");
        assertThat(mandatoryExpression).isNotNull();
        assertThat(mandatoryExpression.getValue(Boolean.class)).isTrue();
    }

    @Test
    void enforcesManualAcknowledgeModeOnListenerContainerFactory() {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();

        postProcessor.postProcessAfterInitialization(factory, "rabbitListenerContainerFactory");

        Object ackMode = ReflectionTestUtils.getField(factory, "acknowledgeMode");
        assertThat(ackMode).isEqualTo(AcknowledgeMode.MANUAL);
    }

    @Test
    void allManualAckRabbitListenersExplicitlyDeclareManualAckMode() {
        for (Class<?> consumerClass : List.of(MQConsumer.class, ImagePollConsumer.class)) {
            List<Method> listeners = Arrays.stream(consumerClass.getDeclaredMethods())
                    .filter(m -> m.isAnnotationPresent(RabbitListener.class))
                    .toList();
            assertThat(listeners).isNotEmpty();
            for (Method method : listeners) {
                RabbitListener annotation = method.getAnnotation(RabbitListener.class);
                assertThat(annotation.ackMode())
                        .as("%s.%s should declare ackMode=MANUAL", consumerClass.getSimpleName(), method.getName())
                        .isEqualTo("MANUAL");
            }
        }
    }
}
