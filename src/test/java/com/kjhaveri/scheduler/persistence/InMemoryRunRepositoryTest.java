package com.kjhaveri.scheduler.persistence;

import com.kjhaveri.scheduler.domain.DefinitionValidator;
import com.kjhaveri.scheduler.domain.Run;
import com.kjhaveri.scheduler.domain.StepDefinitionDraft;
import com.kjhaveri.scheduler.domain.WorkflowDefinition;
import com.kjhaveri.scheduler.domain.WorkflowDefinitionDraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryRunRepositoryTest {

    private static final WorkflowDefinition WORKFLOW = new DefinitionValidator().validate(
            new WorkflowDefinitionDraft("wf", List.of(new StepDefinitionDraft("a", 1, 1, List.of()))));

    private final InMemoryRunRepository repository = new InMemoryRunRepository();

    @Test
    @DisplayName("T-48 an unknown run has no lock and no entry, and looking it up creates neither (D-057)")
    void unknownRunCreatesNothing() {
        assertThat(repository.findLock("run-404")).isEmpty();
        assertThat(repository.findById("run-404")).isEmpty();

        assertThat(repository.findLock("run-404")).isEmpty();
        assertThat(repository.findById("run-404")).isEmpty();
    }

    @Test
    @DisplayName("a created run has a lock, and it is the same lock every time")
    void createdRunHasOneLock() {
        String runId = create("r1");

        assertThat(repository.findLock(runId)).isPresent();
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
    @DisplayName("saving a run the repository holds keeps it findable")
    void saveOfHeldRun() {
        String runId = create("r1");
        Run run = repository.findById(runId).orElseThrow();

        repository.save(run);

        assertThat(repository.findById(runId)).containsSame(run);
    }

    @Test
    @DisplayName("saving a run the repository does not hold is a programming error")
    void saveOfUnknownRunThrows() {
        Run stranger = new Run("run-9", "r9", WORKFLOW);

        assertThatThrownBy(() -> repository.save(stranger)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("saving a different Run object with a held runId is a programming error")
    void saveOfOtherObjectWithSameIdThrows() {
        String runId = create("r1");

        assertThatThrownBy(() -> repository.save(new Run(runId, "r1", WORKFLOW)))
                .isInstanceOf(IllegalStateException.class);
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
