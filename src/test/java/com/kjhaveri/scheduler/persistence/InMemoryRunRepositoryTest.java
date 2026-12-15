package com.kjhaveri.scheduler.persistence;

import com.kjhaveri.scheduler.domain.ClaimedStep;
import com.kjhaveri.scheduler.domain.CompletionResult;
import com.kjhaveri.scheduler.domain.DefinitionValidator;
import com.kjhaveri.scheduler.domain.DomainException;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import static com.kjhaveri.scheduler.domain.RunRepository.LockMode.SKIP;
import static com.kjhaveri.scheduler.domain.RunRepository.LockMode.WAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

class InMemoryRunRepositoryTest {

    private static final WorkflowDefinition WORKFLOW = new DefinitionValidator().validate(
            new WorkflowDefinitionDraft("wf", List.of(new StepDefinitionDraft("a", 1, 1, List.of()))));

    private final InMemoryRunRepository repository = new InMemoryRunRepository();

    @Test
    @DisplayName("T-48 an unknown run does not exist, read and update give empty, and none of them creates it (D-057)")
    void unknownRunCreatesNothing() {
        assertThat(repository.exists("run-404")).isFalse();
        assertThat(repository.read("run-404", WAIT, Run::version)).isEmpty();
        assertThat(repository.update("run-404", SKIP, Run::version, result -> fail("afterSave on an unknown run")))
                .isEmpty();

        assertThat(repository.exists("run-404")).isFalse();
        assertThat(repository.findLock("run-404")).isEmpty();
        assertThat(repository.runIds()).isEmpty();
    }

    @Test
    @DisplayName("a created run has a lock, and it is the same lock every time")
    void createdRunHasOneLock() {
        String runId = create("r1");

        assertThat(repository.exists(runId)).isTrue();
        assertThat(repository.findLock(runId).orElseThrow()).isSameAs(repository.findLock(runId).orElseThrow());
    }

    @Test
    @DisplayName("each run has its own lock")
    void runsHaveDifferentLocks() {
        String first = create("r1");
        String second = create("r2");

        assertThat(repository.findLock(first).orElseThrow()).isNotSameAs(repository.findLock(second).orElseThrow());
    }

    @Test
    @DisplayName("T-116 read and update run their work holding the run's lock, and release it afterwards")
    void workRunsUnderTheLock() {
        String runId = create("r1");
        ReentrantLock lock = (ReentrantLock) repository.findLock(runId).orElseThrow();
        List<Boolean> held = new ArrayList<>();

        repository.read(runId, WAIT, run -> held.add(lock.isHeldByCurrentThread()));
        repository.update(runId, WAIT, run -> held.add(lock.isHeldByCurrentThread()),
                result -> held.add(lock.isHeldByCurrentThread()));

        assertThat(held).containsExactly(true, true, true);
        assertThat(lock.isLocked()).isFalse();
    }

    @Test
    @DisplayName("T-116 update stores the change, then calls afterSave with the change's result")
    void updateStoresThenCallsAfterSave() {
        String runId = create("r1");
        List<Object> afterSave = new ArrayList<>();

        Optional<List<ClaimedStep>> claimed = repository.update(runId, WAIT, run -> run.claim("w1", 1), afterSave::add);

        assertThat(claimed).contains(List.of(new ClaimedStep("a", 1)));
        assertThat(afterSave).containsExactly(List.of(new ClaimedStep("a", 1)));
        assertThat(repository.read(runId, WAIT, Run::version)).contains(1L);
    }

    @Test
    @DisplayName("T-116 a change that throws stores nothing, skips afterSave and still releases the lock")
    void failedChangeSkipsAfterSave() {
        String runId = create("r1");

        assertThatThrownBy(() -> repository.update(runId, WAIT,
                run -> run.complete("a", "w1", 1, CompletionResult.SUCCESS),
                result -> fail("afterSave after a rejected change")))
                .isInstanceOf(DomainException.class);

        assertThat(repository.read(runId, WAIT, Run::version)).contains(0L);
        assertThat(repository.findLock(runId).orElseThrow().tryLock()).isTrue();
    }

    @Test
    @DisplayName("T-116 under SKIP, a run another thread holds gives empty at once and is not changed")
    void skipBusyRun() throws Exception {
        String runId = create("r1");
        Lock lock = repository.findLock(runId).orElseThrow();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> holder = executor.submit(() -> {
                lock.lock();
                try {
                    held.countDown();
                    release.await(10, TimeUnit.SECONDS);
                } finally {
                    lock.unlock();
                }
                return null;
            });
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            try {
                assertThat(repository.read(runId, SKIP, Run::version)).isEmpty();
                assertThat(repository.update(runId, SKIP, run -> run.claim("w1", 1),
                        result -> fail("afterSave on a busy run"))).isEmpty();
            } finally {
                release.countDown();
            }
            holder.get(10, TimeUnit.SECONDS);
        }
        assertThat(repository.read(runId, WAIT, Run::version)).contains(0L);
    }

    @Test
    @DisplayName("D-063 runIds() is empty for a new store")
    void runIdsEmpty() {
        assertThat(repository.runIds()).isEmpty();
    }

    @Test
    @DisplayName("D-063 runIds() lists every stored run, and the list is unmodifiable")
    void runIdsListsEveryRun() {
        String first = create("r1");
        String second = create("r2");

        List<String> runIds = repository.runIds();

        assertThat(runIds).containsExactlyInAnyOrder(first, second);
        assertThatThrownBy(() -> runIds.add("run-x")).isInstanceOf(UnsupportedOperationException.class);
    }

    private String create(String requestId) {
        return repository.createIfAbsent("wf", requestId, () -> new Run("run-" + requestId, requestId, WORKFLOW))
                .runId();
    }
}
