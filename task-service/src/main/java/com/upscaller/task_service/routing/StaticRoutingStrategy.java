package com.upscaller.task_service.routing;

import com.upscaller.task_service.analysis.ImageFeatures;
import org.springframework.stereotype.Component;

/** Baseline: scale -> one default model on its default pool (the pre-routing behaviour). */
@Component
public class StaticRoutingStrategy extends BaseRoutingStrategy {

    private final RoutingProperties props;

    public StaticRoutingStrategy(ModelCatalog catalog, RoutingProperties props) {
        super(catalog);
        this.props = props;
    }

    @Override
    public String name() {
        return "static";
    }

    @Override
    protected RoutingDecision decide(ImageFeatures f, int scale, SystemState state) {
        String family = props.getStaticStrategy().getFamily();
        return decision(require(family, scale), f, "static: default " + family + " model for x" + scale);
    }
}
