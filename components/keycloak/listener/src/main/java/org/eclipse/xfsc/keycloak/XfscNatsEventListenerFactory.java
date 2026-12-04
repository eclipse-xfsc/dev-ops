package org.eclipse.xfsc.keycloak;

import io.nats.client.Connection;
import io.nats.client.Nats;
import io.nats.client.Options;

import org.jboss.logging.Logger;
import org.keycloak.Config;
import org.keycloak.events.EventListenerProvider;
import org.keycloak.events.EventListenerProviderFactory;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

public final class XfscNatsEventListenerFactory
        implements EventListenerProviderFactory {

    private static final Logger LOG =
            Logger.getLogger(XfscNatsEventListenerFactory.class);

    private volatile Connection connection;

    @Override
    public void init(Config.Scope config) {

        String url = System.getenv()
                .getOrDefault("NATS_URL", "nats://localhost:4222");

        Options options = new Options.Builder()
                .server(url)
                .connectionTimeout(Duration.ofSeconds(5))
                .reconnectWait(Duration.ofSeconds(5))
                .maxReconnects(-1)
                .connectionListener((conn, event) ->
                        LOG.infof(
                                "NATS connection event: %s, status: %s",
                                event,
                                conn.getStatus()
                        ))
                .build();

        long attempt = 0;

        while (true) {

            attempt++;

            try {
                LOG.infof(
                        "Connecting to NATS, attempt %d",
                        attempt
                );

                connection = Nats.connect(options);

                LOG.info("Successfully connected to NATS");
                return;

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                throw new IllegalStateException(
                        "NATS initialization interrupted", e
                );

            } catch (Exception e) {

                LOG.warnf(
                        "NATS connection attempt %d failed: %s. "
                                + "Retrying in 5 seconds.",
                        attempt,
                        e.getClass().getSimpleName()
                );
            }

            try {
                Thread.sleep(5000);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();

                throw new IllegalStateException(
                        "NATS retry interrupted", e
                );
            }
        }
    }

    @Override
    public void postInit(KeycloakSessionFactory factory) {
    }

    @Override
    public EventListenerProvider create(KeycloakSession session) {
        return new XfscNatsEventListener(session, this);
    }

    @Override
    public String getId() {
        return "xfsc-nats";
    }

    @Override
    public boolean isGlobal() {
        return true;
    }

    void publish(String subject, String payload) {

        Connection current = connection;

        try {

            if (current == null
                    || current.getStatus() != Connection.Status.CONNECTED) {

                LOG.errorf(
                        "NATS unavailable, event not delivered: %s",
                        subject
                );

                return;
            }

            LOG.infof("Publishing NATS event: %s", subject);

            current.publish(
                    subject,
                    payload.getBytes(StandardCharsets.UTF_8)
            );

            current.flush(Duration.ofSeconds(2));

            LOG.infof("NATS event published: %s", subject);

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();
            LOG.warnf("NATS publish interrupted: %s", subject);

        } catch (Exception e) {

            LOG.errorf(e, "Failed to publish %s", subject);
        }
    }

    @Override
    public void close() {

        if (connection != null) {

            try {

                LOG.info("Closing NATS connection");
                connection.close();

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
            }
        }
    }
}