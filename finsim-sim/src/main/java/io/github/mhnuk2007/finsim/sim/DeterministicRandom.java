package io.github.mhnuk2007.finsim.sim;

import java.util.Objects;
import java.util.Random;

/** Deterministic pseudo-random number generator for reproducible fault evaluation. */
public final class DeterministicRandom {

  public static final int STATE_VERSION = 2;
  private static final long MULTIPLIER = 0x5DEECE66DL;
  private static final long INCREMENT = 0xBL;
  private static final long MASK = (1L << 48) - 1;

  /** The cursor is the exact 48-bit state. The public call count alone cannot reconstruct it. */
  public record State(long seed, long drawIndex, int version, long cursor) {
    public State {
      if (version != STATE_VERSION) {
        throw new IllegalArgumentException("Unsupported PRNG state version: " + version);
      }
      if (drawIndex < 0 || cursor < 0 || cursor > MASK) {
        throw new IllegalArgumentException("Invalid PRNG draw index or cursor");
      }
    }

    /** Upgrades a legacy evaluator snapshot, where every recorded draw was a double. */
    public State(long seed, long drawIndex) {
      this(seed, drawIndex, STATE_VERSION, legacyCursor(seed, drawIndex));
    }
  }

  private static long legacyCursor(long seed, long doubles) {
    long cursor = (seed ^ MULTIPLIER) & MASK;
    // One nextDouble consumes two LCG steps. Square that affine transform for each
    // successive bit of the count, reducing modulo 2^48 even on long overflow.
    long multiplier = (MULTIPLIER * MULTIPLIER) & MASK;
    long increment = ((MULTIPLIER + 1) * INCREMENT) & MASK;
    for (long n = doubles; n > 0; n >>>= 1) {
      if ((n & 1) != 0) {
        cursor = (cursor * multiplier + increment) & MASK;
      }
      increment = ((multiplier + 1) * increment) & MASK;
      multiplier = (multiplier * multiplier) & MASK;
    }
    return cursor;
  }

  /** Keep Random's bounded rejection sampling and double construction, including every retry. */
  private static final class CursorRandom extends Random {
    private long cursor;

    CursorRandom(long cursor) {
      super(0L);
      this.cursor = cursor;
    }

    @Override
    protected int next(int bits) {
      // The recurrence specified by java.util.Random.next(int).
      cursor = (cursor * MULTIPLIER + INCREMENT) & MASK;
      return (int) (cursor >>> (48 - bits));
    }
  }

  private static final Random SEED_GENERATOR = new Random();

  private final long seed;
  private final CursorRandom random;
  private long drawIndex;

  public DeterministicRandom(Long seed) {
    this.seed = seed != null ? seed : nextGeneratedSeed();
    this.random = new CursorRandom((this.seed ^ MULTIPLIER) & MASK);
  }

  private DeterministicRandom(State state) {
    this.seed = state.seed();
    this.random = new CursorRandom(state.cursor());
    this.drawIndex = state.drawIndex();
  }

  private static long nextGeneratedSeed() {
    synchronized (SEED_GENERATOR) {
      return SEED_GENERATOR.nextLong();
    }
  }

  /** Restores an exact snapshot without replaying earlier draws. */
  public static DeterministicRandom fromState(State state) {
    return new DeterministicRandom(Objects.requireNonNull(state, "state must not be null"));
  }

  public synchronized double nextDouble() {
    drawIndex = Math.incrementExact(drawIndex);
    return random.nextDouble();
  }

  public synchronized int nextInt(int bound) {
    if (bound <= 0) {
      throw new IllegalArgumentException("bound must be positive");
    }
    drawIndex = Math.incrementExact(drawIndex);
    return random.nextInt(bound);
  }

  public long seed() {
    return seed;
  }

  public synchronized long drawIndex() {
    return drawIndex;
  }

  public synchronized State snapshotState() {
    return new State(seed, drawIndex, STATE_VERSION, random.cursor);
  }
}
