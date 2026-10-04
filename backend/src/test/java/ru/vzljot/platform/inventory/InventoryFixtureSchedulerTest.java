package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.core.context.SecurityContextHolder;

class InventoryFixtureSchedulerTest {
    final UUID installation=UUID.randomUUID();
    final InventoryRefreshService service=mock(InventoryRefreshService.class);
    final InventoryRefreshState state=mock(InventoryRefreshState.class);
    final InventoryFixtureScheduler.Target target=new InventoryFixtureScheduler.Target(installation,3,()->null);
    InventoryFixtureScheduler scheduler(List<InventoryFixtureScheduler.Target> targets) {
        when(state.status(any())).thenReturn(new InventoryRefreshService.Status("NEVER_PUBLISHED","FULL",3,0,null,null,null,300));
        return new InventoryFixtureScheduler(service,state,()->targets);
    }
    @Test void failuresDoNotDisableLaterTicksAndRegistrationCannotBeChanged() {
        var mutable=new java.util.ArrayList<>(List.of(target));
        try(var ignored=new SchedulerClose(scheduler(mutable))) {
            var timer=ignored.timer;
            mutable.clear();
            when(service.refreshScheduledFixture(eq(installation),eq(3L),same(target.source())))
                .thenThrow(new IllegalStateException("private credentials"))
                .thenReturn(Optional.empty());
            timer.tickFixture(0);timer.tickFixture(0);
            verify(service,times(2)).refreshScheduledFixture(installation,3,target.source());
            timer.close();timer.tickFixture(0);timer.start();
            verifyNoMoreInteractions(service);
        }
    }
    @Test void overlappingTicksDoNotEnterCoordinatorTwice() throws Exception {
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var timer=scheduler(List.of(target));
        when(service.refreshScheduledFixture(any(),anyLong(),any())).thenAnswer(i->{entered.countDown();assertThat(release.await(5,TimeUnit.SECONDS)).isTrue();return Optional.empty();});
        var thread=Thread.ofPlatform().start(()->timer.tickFixture(0));
        try {
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();timer.tickFixture(0);
            verify(service,times(1)).refreshScheduledFixture(any(),anyLong(),any());
        } finally {release.countDown();thread.join(5000);timer.close();}
        assertThat(thread.isAlive()).isFalse();
    }
    @Test void realTimersIsolateTargetsAndDoNotInheritUserContext() throws Exception {
        var second=new InventoryFixtureScheduler.Target(UUID.randomUUID(),3,()->null);
        var blocked=new CountDownLatch(1);var release=new CountDownLatch(1);var otherRan=new CountDownLatch(1);
        var clean=new AtomicBoolean();
        var timer=scheduler(List.of(target,second));
        when(service.refreshScheduledFixture(eq(installation),anyLong(),any())).thenAnswer(i->{blocked.countDown();release.await(5,TimeUnit.SECONDS);return Optional.empty();});
        when(service.refreshScheduledFixture(eq(second.installation()),anyLong(),any())).thenAnswer(i->{
            clean.set(SecurityContextHolder.getContext().getAuthentication()==null);otherRan.countDown();return Optional.empty();});
        SecurityContextHolder.setStrategyName(SecurityContextHolder.MODE_INHERITABLETHREADLOCAL);
        SecurityContextHolder.getContext().setAuthentication(new org.springframework.security.authentication.TestingAuthenticationToken("private user","private password"));
        try {
            timer.start();timer.start();
            assertThat(blocked.await(5,TimeUnit.SECONDS)).isTrue();
            assertThat(otherRan.await(5,TimeUnit.SECONDS)).isTrue();assertThat(clean).isTrue();
        } finally {timer.close();release.countDown();SecurityContextHolder.clearContext();SecurityContextHolder.setStrategyName(SecurityContextHolder.MODE_THREADLOCAL);}
    }
    @Test void startupRequiresBoundedUniqueRegistrationsAndCurrentFullOwnership() {
        assertThatThrownBy(()->scheduler(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->scheduler(List.of(target,target))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->scheduler(List.of(target,new InventoryFixtureScheduler.Target(UUID.randomUUID(),3,()->null),new InventoryFixtureScheduler.Target(UUID.randomUUID(),3,()->null)))).isInstanceOf(IllegalArgumentException.class);
        when(state.status(any())).thenReturn(new InventoryRefreshService.Status("OWNERSHIP_PENDING","PILOT",3,0,null,null,null,300));
        InventoryCaptureExecutorTest.fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->new InventoryFixtureScheduler(service,state,()->List.of(target)));
        when(state.status(any())).thenReturn(new InventoryRefreshService.Status("FRESH","FULL",4,0,null,null,null,300));
        InventoryCaptureExecutorTest.fails("INVENTORY_PUBLICATION_OWNER_CONFLICT",()->new InventoryFixtureScheduler(service,state,()->List.of(target)));
        doThrow(InventorySnapshot.failure("INVENTORY_LIVE_ACTIVATION_PENDING")).when(state).status(any());
        InventoryCaptureExecutorTest.fails("INVENTORY_LIVE_ACTIVATION_PENDING",()->new InventoryFixtureScheduler(service,state,()->List.of(target)));
        verifyNoInteractions(service);
    }
    @Test void disabledByDefaultAndOptInWithoutExplicitSourcesFailsStartup() {
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=verification")
            .withUserConfiguration(InventoryFixtureScheduler.class).run(c->assertThat(c).hasNotFailed().doesNotHaveBean(InventoryFixtureScheduler.class));
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=verification","app.inventory.fixture-schedule.enabled=true")
            .withBean(InventoryRefreshService.class,()->service).withBean(InventoryRefreshState.class,()->state)
            .withUserConfiguration(InventoryFixtureScheduler.class).run(c->assertThat(c).hasFailed());
    }
    private record SchedulerClose(InventoryFixtureScheduler timer) implements AutoCloseable {
        public void close() {timer.close();}
    }
}
