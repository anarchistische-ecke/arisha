package ru.vzljot.platform.inventory;

import java.lang.annotation.*;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Profiles;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Shared engine: disposable verification, or explicitly configured production. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Conditional(InventoryRuntime.Enabled.class)
@interface InventoryRuntime {
    final class Enabled implements Condition {
        @Override public boolean matches(ConditionContext context,AnnotatedTypeMetadata metadata) {
            var env=context.getEnvironment();
            return env.acceptsProfiles(Profiles.of("verification & !production"))
                || env.acceptsProfiles(Profiles.of("production"))
                    && env.getProperty("app.inventory.production.enabled",Boolean.class,false);
        }
    }
}
