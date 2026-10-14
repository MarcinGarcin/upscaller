package com.upscaller.inference_worker.inference;

import com.upscaller.inference_worker.config.WorkerProperties;
import com.upscaller.inference_worker.error.PermanentProcessingException;
import com.upscaller.inference_worker.inference.ModelRegistry.Registered;
import com.upscaller.inference_worker.model.Profile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Resolves {@code (modelId | profile, scale)} to an engine (T-101).
 * Explicit {@code modelId} wins; otherwise the profile picks the first available family.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EngineSelector {

    public record Selection(Registered registered, boolean downgraded) {
    }

    private final ModelRegistry registry;
    private final WorkerProperties props;

    static List<String> families(Profile p) {
        return switch (p) {
            case FAST -> List.of("bicubic");
            case BALANCED -> List.of("compact", "anime");
            case QUALITY -> List.of("quality");
        };
    }

    public Selection select(String modelId, Profile profile, int scale) {
        Profile wanted = profile == null ? Profile.BALANCED : profile;
        if (modelId != null && !modelId.isBlank()) {
            Optional<Registered> r = registry.get(modelId);
            if (r.isPresent()) {
                if (r.get().info().scale() != scale) {
                    throw new PermanentProcessingException("Model " + modelId + " is x" + r.get().info().scale()
                            + ", task requires x" + scale);
                }
                return new Selection(r.get(), false);
            }
            if (!props.isFallbackDowngrade()) {
                throw new PermanentProcessingException("Requested model '" + modelId
                        + "' is not loaded on this worker (loaded: " + loadedIds() + ")");
            }
            log.warn("Model {} unavailable, downgrading from profile {}", modelId, wanted);
            return resolveProfile(wanted, scale, true);
        }
        return resolveProfile(wanted, scale, false);
    }

    private Selection resolveProfile(Profile wanted, int scale, boolean alreadyDowngraded) {
        // Preferred profile first; then, only if allowed, progressively cheaper ones.
        Profile[] order = switch (wanted) {
            case QUALITY -> new Profile[]{Profile.QUALITY, Profile.BALANCED, Profile.FAST};
            case BALANCED -> new Profile[]{Profile.BALANCED, Profile.FAST};
            case FAST -> new Profile[]{Profile.FAST};
        };
        for (int i = 0; i < order.length; i++) {
            if (i > 0 && !props.isFallbackDowngrade()) {
                break;
            }
            for (String family : families(order[i])) {
                Optional<Registered> r = registry.findByFamily(family, scale);
                if (r.isPresent()) {
                    return new Selection(r.get(), alreadyDowngraded || i > 0);
                }
            }
        }
        throw new PermanentProcessingException("No engine available for profile " + wanted + " at x" + scale
                + " (loaded: " + loadedIds() + ")");
    }

    private List<String> loadedIds() {
        return registry.all().stream().map(r -> r.info().id()).toList();
    }
}
