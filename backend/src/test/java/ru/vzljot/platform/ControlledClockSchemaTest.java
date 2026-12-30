package ru.vzljot.platform;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;

/** A background tick could consume a scripted instant or see a reset mock between tests. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class ControlledClockSchemaTest extends IsolatedSchemaTest {
    @BeforeAll
    protected final void stopAutomaticTicks() {
        stopSchedulers();
    }
}
