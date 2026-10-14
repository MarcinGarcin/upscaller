package com.upscaller.task_service.routing;

import com.upscaller.task_service.config.TopologyProperties;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitAdmin;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SystemStateServiceTest {

    AmqpAdmin admin = mock(AmqpAdmin.class);
    TopologyProperties topo = new TopologyProperties();
    RoutingProperties props = new RoutingProperties();

    static Properties queue(int depth, int consumers) {
        Properties p = new Properties();
        p.put(RabbitAdmin.QUEUE_MESSAGE_COUNT, depth);
        p.put(RabbitAdmin.QUEUE_CONSUMER_COUNT, consumers);
        return p;
    }

    @Test
    void readsDepthAndConsumersPerPool() {
        when(admin.getQueueProperties("upscale.tasks.fast")).thenReturn(queue(1, 1));
        when(admin.getQueueProperties("upscale.tasks.standard")).thenReturn(queue(5, 2));
        when(admin.getQueueProperties("upscale.tasks.heavy")).thenReturn(null); // queue not declared yet
        SystemStateService s = new SystemStateService(admin, topo, props);

        SystemState st = s.current();
        assertEquals(5, st.pool("standard").queueDepth());
        assertEquals(2, st.pool("standard").consumers());
        assertNull(st.pool("heavy"));
    }

    @Test
    void resultIsCached() {
        props.getLoadAware().setCacheTtlMs(60_000);
        when(admin.getQueueProperties(any())).thenReturn(queue(0, 1));
        SystemStateService s = new SystemStateService(admin, topo, props);
        s.current();
        s.current();
        verify(admin, times(3)).getQueueProperties(any()); // 3 pools, once
    }

    @Test
    void brokerOutageGivesEmptyState() {
        when(admin.getQueueProperties(any())).thenThrow(new AmqpConnectException(new RuntimeException("down")));
        SystemStateService s = new SystemStateService(admin, topo, props);
        assertTrue(s.current().pools().isEmpty());
        assertEquals(0, s.estimatedWaitMs("heavy", 1000));
    }

    @Test
    void averageCostFeedsWaitEstimate() {
        props.getLoadAware().setCacheTtlMs(0);
        when(admin.getQueueProperties("upscale.tasks.heavy")).thenReturn(queue(4, 2));
        when(admin.getQueueProperties("upscale.tasks.fast")).thenReturn(queue(0, 1));
        when(admin.getQueueProperties("upscale.tasks.standard")).thenReturn(queue(0, 1));
        SystemStateService s = new SystemStateService(admin, topo, props);
        s.recordRouted("heavy", 10_000);
        assertEquals(20_000, s.estimatedWaitMs("heavy", 1), 1e-6); // 4 * 10000 / 2
        s.recordRouted("heavy", 20_000); // EWMA 0.2 -> 12000
        assertEquals(24_000, s.estimatedWaitMs("heavy", 1), 1e-6);
    }

    @Test
    void unservedBacklogIsReportedAsUnknown() {
        props.getLoadAware().setCacheTtlMs(0);
        when(admin.getQueueProperties(any())).thenReturn(queue(3, 0));
        assertEquals(-1, new SystemStateService(admin, topo, props).estimatedWaitMs("heavy", 1));
    }
}
