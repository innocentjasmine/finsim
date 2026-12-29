package io.github.mhnuk2007.finsim.simulation;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.mhnuk2007.finsim.core.AccountRef;
import io.github.mhnuk2007.finsim.core.JournalEntryType;
import io.github.mhnuk2007.finsim.core.LedgerInvariants;
import io.github.mhnuk2007.finsim.core.Money;
import io.github.mhnuk2007.finsim.core.PostingDirection;
import io.github.mhnuk2007.finsim.faults.FaultRuleDto;
import io.github.mhnuk2007.finsim.faults.FaultService;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.AccountBalanceView;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.OpeningBalanceAllocation;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostJournalCommand;
import io.github.mhnuk2007.finsim.ledger.LedgerDtos.PostingLine;
import io.github.mhnuk2007.finsim.ledger.LedgerService;
import io.github.mhnuk2007.finsim.sim.CapturedSimulationSnapshot;
import io.github.mhnuk2007.finsim.sim.CapturedSimulationSnapshot.ParticipantStateEntry;
import io.github.mhnuk2007.finsim.sim.DeterministicRandom;
import io.github.mhnuk2007.finsim.sim.FaultEvaluator;
import io.github.mhnuk2007.finsim.sim.FaultEvaluatorSnapshotParticipant;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator.PersistenceStep;
import io.github.mhnuk2007.finsim.sim.SimulationCoordinator.TransitionResult;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIncompatibleException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotIntegrityException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleExceptions.SnapshotNotFoundException;
import io.github.mhnuk2007.finsim.sim.SimulationLifecycleState;
import io.github.mhnuk2007.finsim.sim.SimulationResetContext;
import io.github.mhnuk2007.finsim.sim.VirtualClock;
import io.github.mhnuk2007.finsim.sim.VirtualClockSnapshot;
import io.github.mhnuk2007.finsim.sim.VirtualClockSnapshot.ScheduledEventSummary;
import io.github.mhnuk2007.finsim.sim.VirtualClockSnapshotParticipant;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationSnapshotSummary;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationStatusResponse;
import io.github.mhnuk2007.finsim.simulation.SimulationDtos.SimulationTransitionResponse;
import io.github.mhnuk2007.finsim.simulation.SimulationExceptions.InvalidSimulationRequestException;
import io.github.mhnuk2007.finsim.simulation.SimulationProperties.BaselineBalanceProperty;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationAdvisoryLock;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationSnapshotEntity;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationSnapshotRepository;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationStateEntity;
import io.github.mhnuk2007.finsim.simulation.internal.SimulationStateRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Orchestrates PostgreSQL-backed simulation lifecycle state, named snapshot persistence with
 * integrity checksums, baseline fixture initialization, and two-phase restore/reset coordination.
 */
@Service
public class SimulationLifecycleService {

  private static final Logger log = LoggerFactory.getLogger(SimulationLifecycleService.class);
  private static final int LEGACY_PAYLOAD_SCHEMA_VERSION = 1;
  private static final int PAYLOAD_SCHEMA_VERSION = 2;
  private static final int MAX_SNAPSHOT_NAME_LENGTH = 128;

  record AccountSnapshotEntry(
      String institutionId,
      String accountReference,
      String currency,
      BigDecimal settledBalance,
      BigDecimal reservedBalance) {}

  record PrngSnapshotEntry(long seed, long drawIndex, Integer version, Long cursor) {
    PrngSnapshotEntry(DeterministicRandom.State state) {
      this(state.seed(), state.drawIndex(), state.version(), state.cursor());
    }

    // Only an untagged pair is legacy. Explicit nulls, partial entries and extra fields
    // must never fall back to the double-only interpretation.
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static PrngSnapshotEntry parse(JsonNode node) {
      long seed = integer(node, "seed");
      long index = integer(node, "drawIndex");
      if (node.size() == 2) {
        return new PrngSnapshotEntry(seed, index, null, null);
      }
      if (node.size() != 4) {
        throw new IllegalArgumentException("Invalid PRNG snapshot fields");
      }
      return new PrngSnapshotEntry(
          seed, index, Math.toIntExact(integer(node, "version")), integer(node, "cursor"));
    }

    private static long integer(JsonNode node, String field) {
      JsonNode value = node.path(field);
      if (!value.isIntegralNumber() || !value.canConvertToLong()) {
        throw new IllegalArgumentException("Invalid PRNG snapshot field: " + field);
      }
      return value.longValue();
    }

    DeterministicRandom.State toState(int schemaVersion) {
      if ((schemaVersion == LEGACY_PAYLOAD_SCHEMA_VERSION) != (version == null)) {
        throw new SnapshotIntegrityException("PRNG entry does not match snapshot schema.");
      }
      if (version != null && version != DeterministicRandom.STATE_VERSION) {
        throw new SnapshotIncompatibleException("Unsupported PRNG state version: " + version);
      }
      try {
        return version == null
            ? new DeterministicRandom.State(seed, drawIndex)
            : new DeterministicRandom.State(seed, drawIndex, version, cursor);
      } catch (IllegalArgumentException ex) {
        throw new SnapshotIntegrityException("Invalid PRNG snapshot state.", ex);
      }
    }
  }

  record ExtensionState(int version, JsonNode state) {}

  record SimulationSnapshotPayload(
      int schemaVersion,
      String bootId,
      Instant virtualNow,
      Instant virtualBaseline,
      long virtualNextSequence,
      List<ScheduledEventSummary> pendingEvents,
      List<AccountSnapshotEntry> accounts,
      List<FaultRuleDto> faultRules,
      Map<String, PrngSnapshotEntry> faultPrngStates,
      Map<String, ExtensionState> extensions) {}

  private final SimulationCoordinator coordinator;
  private final SimulationProperties properties;
  private final SimulationControlGuard controlGuard;
  private final VirtualClock virtualClock;
  private final LedgerService ledgerService;
  private final FaultService faultService;
  private final SimulationStateRepository stateRepository;
  private final SimulationSnapshotRepository snapshotRepository;
  private final SimulationAdvisoryLock advisoryLock;
  private final Clock wallClock;
  private final TransactionTemplate transactionTemplate;
  private final ObjectMapper objectMapper;
  private final Map<String, VirtualClockSnapshot> clockSnapshots = new ConcurrentHashMap<>();

  private final List<SimulationSnapshotExtension> extensions;

  public SimulationLifecycleService(
      SimulationCoordinator coordinator,
      SimulationProperties properties,
      SimulationControlGuard controlGuard,
      VirtualClock virtualClock,
      LedgerService ledgerService,
      FaultService faultService,
      SimulationStateRepository stateRepository,
      SimulationSnapshotRepository snapshotRepository,
      SimulationAdvisoryLock advisoryLock,
      Clock wallClock,
      PlatformTransactionManager transactionManager,
      List<SimulationSnapshotExtension> extensions) {
    this.coordinator = Objects.requireNonNull(coordinator, "coordinator");
    this.extensions = List.copyOf(extensions);
    this.properties = Objects.requireNonNull(properties, "properties");
    this.controlGuard = Objects.requireNonNull(controlGuard, "controlGuard");
    this.virtualClock = Objects.requireNonNull(virtualClock, "virtualClock");
    this.ledgerService = Objects.requireNonNull(ledgerService, "ledgerService");
    this.faultService = Objects.requireNonNull(faultService, "faultService");
    this.stateRepository = Objects.requireNonNull(stateRepository, "stateRepository");
    this.snapshotRepository = Objects.requireNonNull(snapshotRepository, "snapshotRepository");
    this.advisoryLock = Objects.requireNonNull(advisoryLock, "advisoryLock");
    this.wallClock = wallClock != null ? wallClock : Clock.systemUTC();
    this.transactionTemplate =
        new TransactionTemplate(
            Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
    this.objectMapper =
        JsonMapper.builder()
            .findAndAddModules()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
            .build();
  }

  /**
   * Initializes a fresh baseline simulation run under PostgreSQL advisory locking at startup,
   * recovering/superseding any stale {@code RESTORE_PENDING} or previous-boot state and failing
   * fast if baseline initialization fails (ADR 0005 D6).
   */
  public String initializeOnStartup() {
    Instant baselineTime = properties.effectiveBaseline();
    String bootId = coordinator.bootId();
    // A prior boot's singleton is diagnostic only. Do not admit work during startup.
    coordinator.initializeState(
        coordinator.status().activeRunId(), SimulationLifecycleState.RESTORE_PENDING);
    try {
      String freshRunId =
          transactionTemplate.execute(
              status -> {
                advisoryLock.acquireInTransaction();
                Optional<SimulationStateEntity> prior =
                    stateRepository.findById(SimulationStateEntity.SINGLETON_ID);
                if (prior.isPresent()) {
                  SimulationStateEntity existing = prior.get();
                  if (existing.getLifecycleStatus() != SimulationLifecycleState.ACTIVE) {
                    stateRepository.archiveInterruptedRun();
                    log.warn(
                        "Recovering stale simulation state status={} sourceRunId={} targetRunId={}"
                            + " bootId={} on startup; starting fresh baseline run.",
                        existing.getLifecycleStatus(),
                        existing.getSourceRunId(),
                        existing.getActiveRunId(),
                        existing.getBootId());
                  } else {
                    log.info(
                        "Superseding prior simulation run {} (bootId={}) with fresh baseline run.",
                        existing.getActiveRunId(),
                        existing.getBootId());
                  }
                }
                String runId = nextRunId();
                faultService.replaceRules(List.of());
                postConfiguredBaselineBalances(runId, baselineTime);
                upsertState(runId, SimulationLifecycleState.ACTIVE, bootId);
                return runId;
              });
      if (freshRunId == null) {
        throw new IllegalStateException("Startup simulation initialization returned null runId.");
      }
      clockSnapshots.clear();
      virtualClock.reset(baselineTime);
      faultService.evaluator().resetAll();
      coordinator.initializeState(freshRunId, SimulationLifecycleState.ACTIVE);
      return freshRunId;
    } catch (RuntimeException ex) {
      coordinator.initializeState(
          coordinator.status().activeRunId(), SimulationLifecycleState.FAILED_RESTORE);
      log.error("Baseline simulation startup initialization failed; failing fast.", ex);
      throw ex;
    }
  }

  /** Captures a consistent snapshot of virtual clock, PRNGs, faults, and ledger balances. */
  public SimulationSnapshotSummary captureSnapshot(String name, String description) {
    controlGuard.requireControlEnabled("POST /api/v1/simulations/snapshots");
    if (name == null || name.isBlank()) {
      throw new InvalidSimulationRequestException("Snapshot 'name' is required.");
    }
    String normalizedName = name.trim();
    if (normalizedName.length() > MAX_SNAPSHOT_NAME_LENGTH) {
      throw new InvalidSimulationRequestException(
          "Snapshot 'name' must not exceed " + MAX_SNAPSHOT_NAME_LENGTH + " characters.");
    }

    return coordinator.captureSnapshot(
        normalizedName,
        description,
        virtualClock.now(),
        captured -> {
          VirtualClockSnapshotParticipant.State clockState =
              extractParticipantState(
                  captured,
                  VirtualClockSnapshotParticipant.PARTICIPANT_ID,
                  VirtualClockSnapshotParticipant.State.class);
          FaultEvaluator.SnapshotState faultPrngState =
              extractParticipantState(
                  captured,
                  FaultEvaluatorSnapshotParticipant.PARTICIPANT_ID,
                  FaultEvaluator.SnapshotState.class);
          VirtualClockSnapshot clockSnapshot =
              clockState
                  .clockSnapshot()
                  .withoutEvents(
                      nameOfEvent ->
                          extensions.stream()
                              .anyMatch(extension -> extension.ownsClockEvent(nameOfEvent)));
          Map<String, ExtensionState> extensionStates = new TreeMap<>();
          for (SimulationSnapshotExtension extension : extensions) {
            extensionStates.put(
                extension.id(),
                new ExtensionState(
                    extension.stateVersion(),
                    extractParticipantState(captured, extension.id(), JsonNode.class)));
          }

          SimulationSnapshotEntity persisted =
              transactionTemplate.execute(
                  status -> {
                    advisoryLock.acquireInTransaction();
                    List<AccountSnapshotEntry> accountEntries =
                        snapshotLedgerAccounts(captured.sourceRunId());
                    List<FaultRuleDto> activeRules = faultService.snapshotActiveRules();
                    Map<String, PrngSnapshotEntry> sortedPrngs = new TreeMap<>();
                    for (Map.Entry<String, DeterministicRandom.State> e :
                        faultPrngState.prngStates().entrySet()) {
                      sortedPrngs.put(e.getKey(), new PrngSnapshotEntry(e.getValue()));
                    }

                    SimulationSnapshotPayload payload =
                        new SimulationSnapshotPayload(
                            PAYLOAD_SCHEMA_VERSION,
                            captured.bootId(),
                            clockSnapshot.now(),
                            clockSnapshot.baseline(),
                            clockSnapshot.nextSequence(),
                            clockSnapshot.pendingEvents(),
                            accountEntries,
                            activeRules,
                            sortedPrngs,
                            extensionStates);
                    String payloadJson = serializePayload(payload);
                    String checksum = sha256Hex(payloadJson);

                    SimulationSnapshotEntity entity =
                        new SimulationSnapshotEntity(
                            captured.snapshotId(),
                            normalizedName,
                            description,
                            captured.sourceRunId(),
                            captured.bootId(),
                            clockSnapshot.now(),
                            payloadJson,
                            checksum,
                            captured.createdAt());
                    return snapshotRepository.save(entity);
                  });
          if (persisted == null) {
            throw new IllegalStateException("Snapshot persistence returned null.");
          }
          clockSnapshots.put(persisted.getSnapshotId(), clockSnapshot);
          return toSummary(persisted);
        });
  }

  /**
   * Restores a previously captured named snapshot into a new {@code simulationRunId}, verifying
   * SHA-256 payload integrity and boot compatibility before mutating state.
   */
  public SimulationTransitionResponse restoreSnapshot(String snapshotId) {
    controlGuard.requireControlEnabled("POST /api/v1/simulations/snapshots/{snapshotId}/restore");
    if (snapshotId == null || snapshotId.isBlank()) {
      throw new InvalidSimulationRequestException("snapshotId is required.");
    }
    String trimmedId = snapshotId.trim();

    SimulationSnapshotEntity entity =
        snapshotRepository
            .findById(trimmedId)
            .orElseThrow(() -> new SnapshotNotFoundException(trimmedId));

    String actualChecksum = sha256Hex(entity.getPayloadJson());
    if (!MessageDigest.isEqual(
        actualChecksum.getBytes(StandardCharsets.UTF_8),
        entity.getChecksumSha256().getBytes(StandardCharsets.UTF_8))) {
      throw new SnapshotIntegrityException(
          "Snapshot '%s' failed SHA-256 checksum verification.".formatted(trimmedId));
    }

    SimulationSnapshotPayload payload = deserializePayload(trimmedId, entity.getPayloadJson());
    String activeBootId = coordinator.status().bootId();
    if (!activeBootId.equals(entity.getBootId()) || !activeBootId.equals(payload.bootId())) {
      throw new SnapshotIncompatibleException(
          "Snapshot '%s' was created in boot '%s' and cannot be restored in boot '%s'."
              .formatted(trimmedId, entity.getBootId(), activeBootId));
    }

    VirtualClockSnapshot clockSnapshot = clockSnapshots.get(trimmedId);
    if (clockSnapshot == null) {
      throw new SnapshotIncompatibleException(
          "Snapshot '%s' has no active in-memory virtual clock image for boot '%s'."
              .formatted(trimmedId, activeBootId));
    }

    if (payload.schemaVersion() != PAYLOAD_SCHEMA_VERSION
        && payload.schemaVersion() != LEGACY_PAYLOAD_SCHEMA_VERSION) {
      throw new SnapshotIncompatibleException(
          "Unsupported snapshot schema: " + payload.schemaVersion());
    }
    if (payload.faultPrngStates() == null) {
      throw new SnapshotIntegrityException("Missing fault PRNG states.");
    }
    Map<String, DeterministicRandom.State> prngMap = new LinkedHashMap<>();
    for (Map.Entry<String, PrngSnapshotEntry> entry : payload.faultPrngStates().entrySet()) {
      if (entry.getKey().isBlank() || entry.getValue() == null) {
        throw new SnapshotIntegrityException("Invalid fault PRNG entry.");
      }
      prngMap.put(entry.getKey(), entry.getValue().toState(payload.schemaVersion()));
    }

    Map<String, ParticipantStateEntry> participantEntries = new LinkedHashMap<>();
    participantEntries.put(
        VirtualClockSnapshotParticipant.PARTICIPANT_ID,
        new ParticipantStateEntry(
            VirtualClockSnapshotParticipant.STATE_VERSION,
            new VirtualClockSnapshotParticipant.State(payload.bootId(), clockSnapshot)));
    participantEntries.put(
        FaultEvaluatorSnapshotParticipant.PARTICIPANT_ID,
        new ParticipantStateEntry(
            FaultEvaluatorSnapshotParticipant.STATE_VERSION,
            new FaultEvaluator.SnapshotState(prngMap)));

    Map<String, ExtensionState> extensionStates =
        payload.extensions() == null ? Map.of() : payload.extensions();
    for (SimulationSnapshotExtension extension : extensions) {
      ExtensionState extensionState = extensionStates.get(extension.id());
      if (extensionState == null || extensionState.state() == null) {
        throw new SnapshotIntegrityException("Missing snapshot state for " + extension.id());
      }
      participantEntries.put(
          extension.id(),
          new ParticipantStateEntry(extensionState.version(), extensionState.state()));
    }

    CapturedSimulationSnapshot reconstructed =
        new CapturedSimulationSnapshot(
            entity.getSnapshotId(),
            entity.getName(),
            entity.getDescription(),
            entity.getSourceRunId(),
            entity.getBootId(),
            entity.getVirtualTimestamp(),
            entity.getCreatedAt(),
            participantEntries);

    String targetRunId = nextRunId();
    TransitionResult result =
        coordinator.restore(
            reconstructed,
            targetRunId,
            activation(
                runId -> {
                  faultService.replaceRules(payload.faultRules());
                  restoreLedgerBalances(runId, entity.getVirtualTimestamp(), payload.accounts());
                  for (SimulationSnapshotExtension extension : extensions) {
                    extension.restoreRows(runId, extensionStates.get(extension.id()).state());
                  }
                }),
            runId -> {
              for (SimulationSnapshotExtension extension : extensions) {
                extension.activateRestored(runId, extensionStates.get(extension.id()).state());
              }
            });
    return new SimulationTransitionResponse(
        result.simulationRunId(),
        trimmedId,
        result.lifecycleState(),
        virtualClock.now(),
        result.durationMs());
  }

  /** Resets mutable simulation state to configured baseline into a fresh simulation run. */
  public SimulationTransitionResponse resetToBaseline() {
    controlGuard.requireControlEnabled("POST /api/v1/simulations/reset");
    Instant baselineTime = properties.effectiveBaseline();
    SimulationResetContext context = new SimulationResetContext(nextRunId(), baselineTime);
    TransitionResult result =
        coordinator.reset(
            context,
            activation(
                runId -> {
                  faultService.replaceRules(List.of());
                  postConfiguredBaselineBalances(runId, baselineTime);
                }));
    return new SimulationTransitionResponse(
        result.simulationRunId(),
        null,
        result.lifecycleState(),
        virtualClock.now(),
        result.durationMs());
  }

  /** Both transactions run under the same drain, with no connection held during activation. */
  private PersistenceStep activation(Consumer<String> persistRows) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException(
          "Simulation activation requires its own transaction boundaries");
    }
    return new Activation(persistRows);
  }

  private final class Activation implements PersistenceStep, TransactionSynchronization {
    private final String bootId = coordinator.bootId();
    private final Consumer<String> persistRows;
    private boolean mayHaveCommitted;

    Activation(Consumer<String> persistRows) {
      this.persistRows = persistRows;
    }

    @Override
    public void afterCompletion(int status) {
      mayHaveCommitted = status != STATUS_ROLLED_BACK;
    }

    @Override
    public boolean mayHaveCommitted() {
      return mayHaveCommitted;
    }

    @Override
    public void execute(String targetRunId) {
      // Resolve the live source only after the coordinator has drained work.
      String source = coordinator.status().activeRunId();
      transactionTemplate.executeWithoutResult(
          status -> {
            advisoryLock.acquireInTransaction();
            TransactionSynchronizationManager.registerSynchronization(this);
            SimulationStateEntity state =
                stateRepository.findById(SimulationStateEntity.SINGLETON_ID).orElseThrow();
            boolean recovering = state.getLifecycleStatus() != SimulationLifecycleState.ACTIVE;
            if (!bootId.equals(state.getBootId())
                || !source.equals(recovering ? state.getSourceRunId() : state.getActiveRunId())) {
              throw new IllegalStateException("Simulation lifecycle source has been superseded");
            }
            if (recovering) {
              stateRepository.archiveInterruptedRun();
            }
            persistRows.accept(targetRunId);
            state.beginActivation(source, targetRunId, Instant.now(wallClock));
          });
    }

    @Override
    public void finish(String targetRunId, SimulationLifecycleState outcome) {
      try {
        transactionTemplate.executeWithoutResult(
            status -> {
              advisoryLock.acquireInTransaction();
              if (stateRepository.finishPending(
                      bootId, targetRunId, outcome.name(), Instant.now(wallClock))
                  != 1) {
                throw new IllegalStateException(
                    "Pending simulation target has been superseded: " + targetRunId);
              }
            });
      } catch (RuntimeException failure) {
        log.error(
            "Cannot persist {} for simulation target {} in boot {}",
            outcome,
            targetRunId,
            bootId,
            failure);
        throw failure;
      }
    }
  }

  public SimulationStatusResponse status() {
    SimulationCoordinator.Status status = coordinator.status();
    return new SimulationStatusResponse(
        status.activeRunId(),
        status.lifecycleState(),
        status.bootId(),
        virtualClock.now(),
        status.inFlightOperations(),
        status.draining(),
        controlGuard.isControlEnabled());
  }

  private void postConfiguredBaselineBalances(String runId, Instant virtualTimestamp) {
    List<BaselineBalanceProperty> configured = properties.effectiveBaselineBalances();
    if (configured.isEmpty()) {
      return;
    }
    List<OpeningBalanceAllocation> allocations =
        configured.stream()
            .map(
                b ->
                    new OpeningBalanceAllocation(
                        AccountRef.of(b.institutionId(), b.accountReference()),
                        Money.of(b.amount(), b.currency())))
            .toList();
    ledgerService.postOpeningBalances(
        runId, "opening-" + runId, virtualTimestamp, null, allocations);
  }

  private List<AccountSnapshotEntry> snapshotLedgerAccounts(String sourceRunId) {
    List<AccountBalanceView> views = ledgerService.listAccountBalances(sourceRunId);
    List<AccountSnapshotEntry> entries = new ArrayList<>();
    for (AccountBalanceView view : views) {
      if (LedgerService.FIXTURE_EQUITY.equals(view.account())) {
        continue;
      }
      entries.add(
          new AccountSnapshotEntry(
              view.account().institutionId(),
              view.account().accountReference(),
              view.currency(),
              view.settledBalance(),
              view.reservedBalance()));
    }
    return entries;
  }

  private void restoreLedgerBalances(
      String targetRunId, Instant virtualTimestamp, List<AccountSnapshotEntry> accounts) {
    if (accounts == null || accounts.isEmpty()) {
      return;
    }

    Map<String, BigDecimal> netCreditsByCurrency = new LinkedHashMap<>();
    List<PostingLine> lines = new ArrayList<>();
    List<AccountSnapshotEntry> holdsToRestore = new ArrayList<>();

    for (AccountSnapshotEntry account : accounts) {
      BigDecimal settled = LedgerInvariants.normalize(account.settledBalance());
      BigDecimal reserved = LedgerInvariants.normalize(account.reservedBalance());
      AccountRef accountRef = AccountRef.of(account.institutionId(), account.accountReference());
      if (settled.signum() > 0) {
        lines.add(
            new PostingLine(
                accountRef, PostingDirection.CREDIT, new Money(settled, account.currency())));
        netCreditsByCurrency.merge(account.currency(), settled, BigDecimal::add);
      } else if (settled.signum() < 0) {
        BigDecimal abs = settled.abs();
        lines.add(
            new PostingLine(
                accountRef, PostingDirection.DEBIT, new Money(abs, account.currency())));
        netCreditsByCurrency.merge(account.currency(), abs.negate(), BigDecimal::add);
      }
      if (reserved.signum() > 0) {
        holdsToRestore.add(account);
      }
    }

    for (Map.Entry<String, BigDecimal> entry : netCreditsByCurrency.entrySet()) {
      BigDecimal net = LedgerInvariants.normalize(entry.getValue());
      if (net.signum() > 0) {
        lines.add(
            new PostingLine(
                LedgerService.FIXTURE_EQUITY,
                PostingDirection.DEBIT,
                new Money(net, entry.getKey())));
      } else if (net.signum() < 0) {
        lines.add(
            new PostingLine(
                LedgerService.FIXTURE_EQUITY,
                PostingDirection.CREDIT,
                new Money(net.abs(), entry.getKey())));
      }
    }

    if (!lines.isEmpty()) {
      ledgerService.postEntry(
          new PostJournalCommand(
              targetRunId,
              "restore-" + targetRunId,
              "restore-opening-" + targetRunId,
              JournalEntryType.OPENING,
              null,
              null,
              virtualTimestamp,
              "Snapshot restore opening balances for run " + targetRunId,
              lines));
    }

    for (AccountSnapshotEntry held : holdsToRestore) {
      ledgerService.placeHold(
          targetRunId,
          AccountRef.of(held.institutionId(), held.accountReference()),
          new Money(LedgerInvariants.normalize(held.reservedBalance()), held.currency()));
    }
  }

  private void upsertState(String runId, SimulationLifecycleState lifecycleStatus, String bootId) {
    Instant now = Instant.now(wallClock);
    SimulationStateEntity state =
        stateRepository
            .findById(SimulationStateEntity.SINGLETON_ID)
            .map(
                existing -> {
                  existing.update(runId, lifecycleStatus, bootId, now);
                  return existing;
                })
            .orElseGet(() -> new SimulationStateEntity(runId, lifecycleStatus, bootId, now));
    stateRepository.save(state);
  }

  private <T> T extractParticipantState(
      CapturedSimulationSnapshot snapshot, String participantId, Class<T> type) {
    ParticipantStateEntry entry = snapshot.participants().get(participantId);
    if (entry == null || !type.isInstance(entry.state())) {
      throw new IllegalStateException(
          "Captured snapshot '%s' missing participant '%s' of type %s."
              .formatted(snapshot.snapshotId(), participantId, type.getSimpleName()));
    }
    return type.cast(entry.state());
  }

  private String serializePayload(SimulationSnapshotPayload payload) {
    try {
      return objectMapper.writeValueAsString(payload);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("Failed to serialize simulation snapshot payload.", ex);
    }
  }

  private SimulationSnapshotPayload deserializePayload(String snapshotId, String json) {
    try {
      SimulationSnapshotPayload payload =
          objectMapper.readValue(json, SimulationSnapshotPayload.class);
      if (payload == null) {
        throw new SnapshotIntegrityException("Missing snapshot payload.");
      }
      return payload;
    } catch (JsonProcessingException ex) {
      throw new SnapshotIntegrityException(
          "Snapshot '%s' payload could not be parsed.".formatted(snapshotId), ex);
    }
  }

  private static String sha256Hex(String input) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(bytes);
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 algorithm unavailable.", ex);
    }
  }

  private static String nextRunId() {
    return "run-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
  }

  private static SimulationSnapshotSummary toSummary(SimulationSnapshotEntity entity) {
    return new SimulationSnapshotSummary(
        entity.getSnapshotId(),
        entity.getName(),
        entity.getDescription(),
        entity.getSourceRunId(),
        entity.getBootId(),
        entity.getVirtualTimestamp(),
        entity.getCreatedAt(),
        entity.getChecksumSha256());
  }
}
