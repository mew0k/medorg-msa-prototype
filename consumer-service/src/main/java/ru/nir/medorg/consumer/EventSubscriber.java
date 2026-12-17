package ru.nir.medorg.consumer;

import jakarta.jms.Connection;
import jakarta.jms.JMSException;
import jakarta.jms.MessageConsumer;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import jakarta.jms.Topic;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ru.nir.medorg.common.EventJson;

/**
 * Долговременная подписка на тему кадровых событий.
 *
 * <p>Подписка именная: пока сервис недоступен, брокер копит для него события и отдаёт их после
 * возвращения. Сообщение подтверждается только после фиксации локальной транзакции, поэтому
 * доставка «не менее одного раза»; повторы отсекает правило версий.
 */
@Component
public class EventSubscriber {

    private static final Logger log = LoggerFactory.getLogger(EventSubscriber.class);

    private final EventApplier applier;
    private final String brokerUrl;
    private final String topicName;
    private final String service;

    private Connection connection;
    private Session session;
    private MessageConsumer consumer;

    public EventSubscriber(EventApplier applier, @Value("${consumer.broker-url}") String brokerUrl,
                           @Value("${consumer.topic}") String topicName, @Value("${consumer.name}") String service) {
        this.applier = applier;
        this.brokerUrl = brokerUrl;
        this.topicName = topicName;
        this.service = service;
    }

    public synchronized void start() throws JMSException {
        if (connection != null) {
            return;
        }
        ActiveMQConnectionFactory factory = new ActiveMQConnectionFactory(brokerUrl);
        Connection c = factory.createConnection();
        c.setClientID(service);
        Session s = c.createSession(false, Session.CLIENT_ACKNOWLEDGE);
        Topic topic = s.createTopic(topicName);
        MessageConsumer mc = s.createDurableSubscriber(topic, subscriptionName());
        mc.setMessageListener(message -> {
            try {
                String json = ((TextMessage) message).getText();
                applier.apply(EventJson.fromJson(json), ConsumerMode.EVENTS);
                message.acknowledge();
            } catch (Exception e) {
                log.warn("[{}] событие не обработано и будет доставлено повторно: {}", service, e.getMessage());
                try {
                    s.recover();
                } catch (JMSException ignored) {
                    // соединение будет восстановлено клиентом брокера
                }
            }
        });
        c.start();
        connection = c;
        session = s;
        consumer = mc;
        log.info("[{}] подписка на {} открыта", service, topicName);
    }

    /**
     * @param unsubscribe true — подписка удаляется и брокер перестаёт копить события для сервиса
     *                    (сервис выводится из контура); false — подписка сохраняется
     */
    public synchronized void stop(boolean unsubscribe) {
        if (connection == null) {
            return;
        }
        try {
            consumer.close();
            if (unsubscribe) {
                session.unsubscribe(subscriptionName());
            }
            connection.close();
        } catch (JMSException e) {
            log.warn("[{}] ошибка при закрытии подписки: {}", service, e.getMessage());
        } finally {
            connection = null;
            session = null;
            consumer = null;
        }
    }

    private String subscriptionName() {
        return service + "-employee-events";
    }
}
