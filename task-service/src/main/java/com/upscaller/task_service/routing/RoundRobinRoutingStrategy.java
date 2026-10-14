package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Baseline: cycles through the configured model families regardless of content or load. */
@Component
public class RoundRobinRoutingStrategy extends BaseRoutingStrategy {

    private final RoutingProperties props;
    private final AtomicLong counter = new AtomicLong();

    public RoundRobinRoutingStrategy(ModelCatalog catalog, RoutingProperties props) {
        super(catalog);
        this.props = props;
    }

    @Override
    public String name() {
        return "round-robin";
    }

    @Override
    protected RoutingDecision decide(ImageFeatures f, int scale, SystemState state) {
        List<String> families = props.getRoundRobin().getFamilies();
        for (int attempt = 0; attempt < families.size(); attempt++) {
            long n = counter.getAndIncrement();
            String family = families.get((int) (n % families.size()));
            var m = catalog.find(family, scale);
            if (m.isPresent()) {
                return decision(m.get(), f, "round-robin: slot " + n + " -> " + family);
            }
        }
        throw new IllegalStateException("No model available for round-robin at x" + scale);
    }
}
