// This file is part of a Java port of RE2 (https://github.com/google/re2).
// Original RE2 code is Copyright (c) 2009 The RE2 Authors.
// Modifications and Java port Copyright (c) 2026 Eddie Aftandilian.
// Licensed under the BSD 3-Clause License (see LICENSE file).

package org.safere;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class Utf8MatcherResetTest {
  private static final List<String> PATTERNS =
      List.of(
          "abc",
          ".*\\.com",
          "(an)*",
          "a+",
          "^a",
          "a$",
          "(\\w+)@(\\w+)\\.(com|org)",
          "[^ ]+",
          "(?i)straße|STRASSE",
          "é+",
          "\\b\\w",
          "x*",
          "(a|ab)(c|bcd)(d*)",
          "never-present-literal",
          "(?s).*z.*");

  private static final List<String> INPUTS =
      List.of(
          "",
          "a",
          "abc",
          "peter_n@example.com",
          "anabanana",
          "aaa\n",
          "x straße y STRASSE z",
          "éééx é",
          "abcd abcd",
          "word1 word2 word3",
          "z".repeat(3) + "a".repeat(200) + "@b.org",
          "a".repeat(1000));

  @Test
  void resetMatchesAFreshMatcherForEveryOperation() {
    for (String regex : PATTERNS) {
      Pattern pattern = Pattern.compile(regex);
      Utf8Matcher reused = pattern.matcher(Utf8Input.trusted(new byte[0]));
      Utf8Matcher validatedReuse = pattern.matcher(Utf8Input.trusted(new byte[0]));
      // Inputs in both orders, so each one follows longer and shorter predecessors.
      List<String> order = new ArrayList<>(INPUTS);
      order.addAll(INPUTS.reversed());
      for (String text : order) {
        byte[] padded = ("##" + text + "##").getBytes(UTF_8);
        int length = text.getBytes(UTF_8).length;
        String expected = trace(pattern.matcher(Utf8Input.trusted(padded, 2, length)));
        String context = regex + " over " + text;
        assertThat(trace(reused.resetTrusted(padded, 2, length))).as(context).isEqualTo(expected);
        assertThat(trace(validatedReuse.reset(padded, 2, length))).as(context).isEqualTo(expected);
      }
    }
  }

  @Test
  void findFromAStartMatchesTheStringMatcher() {
    for (String regex : PATTERNS) {
      Pattern pattern = Pattern.compile(regex);
      Utf8Matcher utf8 = pattern.matcher(Utf8Input.trusted(new byte[0]));
      for (String text : INPUTS) {
        byte[] bytes = text.getBytes(UTF_8);
        utf8.resetTrusted(bytes, 0, bytes.length);
        Matcher chars = pattern.matcher(text);
        for (int index = 0; index <= text.length(); index = text.offsetByCodePoints(index, 1)) {
          int byteStart = text.substring(0, index).getBytes(UTF_8).length;
          boolean expected = chars.find(index);
          String context = regex + " over " + text + " from " + index;
          assertThat(utf8.find(byteStart)).as(context).isEqualTo(expected);
          if (expected) {
            for (int group = 0; group <= chars.groupCount(); group++) {
              assertThat(utf8.start(group)).as(context).isEqualTo(bytes(text, chars.start(group)));
              assertThat(utf8.end(group)).as(context).isEqualTo(bytes(text, chars.end(group)));
            }
          }
          if (index == text.length()) {
            break;
          }
        }
      }
    }
    byte[] two = "é".getBytes(UTF_8);
    Utf8Matcher matcher = Pattern.compile("x").matcher(Utf8Input.trusted(two));
    assertThatThrownBy(() -> matcher.find(1)).isInstanceOf(IndexOutOfBoundsException.class);
    assertThatThrownBy(() -> matcher.find(3)).isInstanceOf(IndexOutOfBoundsException.class);
  }

  private static int bytes(String text, int charIndex) {
    return charIndex < 0 ? -1 : text.substring(0, charIndex).getBytes(UTF_8).length;
  }

  @Test
  void resetClearsRegionAndMatchState() {
    Pattern pattern = Pattern.compile("b+");
    byte[] first = "aabbbaa".getBytes(UTF_8);
    Utf8Matcher matcher = pattern.matcher(Utf8Input.trusted(first));
    matcher.region(0, 3);
    assertThat(matcher.find()).isTrue();
    byte[] second = "bb".getBytes(UTF_8);
    matcher.resetTrusted(second, 0, second.length);
    assertThat(matcher.regionStart()).isZero();
    assertThat(matcher.regionEnd()).isEqualTo(2);
    assertThatThrownBy(matcher::start).isInstanceOf(IllegalStateException.class);
    assertThat(matcher.matches()).isTrue();
  }

  @Test
  void malformedInputKeepsThePreviousInput() {
    Pattern pattern = Pattern.compile("a+");
    byte[] good = "aaa".getBytes(UTF_8);
    Utf8Matcher matcher = pattern.matcher(Utf8Input.trusted(good));
    byte[] bad = {'a', (byte) 0xC3};
    assertThatThrownBy(() -> matcher.reset(bad, 0, bad.length))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(matcher.reset().matches()).isTrue();
    assertThat(matcher.end()).isEqualTo(3);
    assertThatThrownBy(() -> matcher.resetTrusted(good, 2, 2))
        .isInstanceOf(IndexOutOfBoundsException.class);
  }

  @Test
  void replacementAfterResetUsesTheNewInput() {
    Pattern pattern = Pattern.compile("o");
    Utf8Matcher matcher = pattern.matcher(Utf8Input.trusted("foo".getBytes(UTF_8)));
    byte[] next = "bob".getBytes(UTF_8);
    matcher.resetTrusted(next, 0, next.length);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Utf8Sink sink = out::write;
    matcher.replaceAll(sink, Utf8Input.trusted("0".getBytes(UTF_8)));
    assertThat(out.toString(UTF_8)).isEqualTo("b0b");
  }

  @Test
  @DisabledForCrosscheck("HotSpot allocation accounting checks SafeRE implementation behavior")
  void resetAllocatesNothingPerInput() {
    AllocationTracker tracker = allocationTracker();
    long threadId = Thread.currentThread().threadId();
    byte[][] rows = new byte[64][];
    for (int i = 0; i < rows.length; i++) {
      rows[i] = ("user" + i + (i % 3 == 0 ? "@example.com" : "@example.org")).getBytes(UTF_8);
    }
    for (String regex : List.of(".*\\.com", "(\\w+)@(\\w+)\\.(com|org)", "user[0-9]+")) {
      Pattern pattern = Pattern.compile(regex);
      Utf8Matcher matcher = pattern.matcher(Utf8Input.trusted(rows[0]));
      for (int warm = 0; warm < 20_000; warm++) {
        findRows(matcher, rows, 1);
        matchRows(matcher, rows, 1, true);
        matchRows(matcher, rows, 1, false);
      }
      // find() over re-targeted inputs allocates nothing.
      long small = measure(tracker, threadId, () -> findRows(matcher, rows, 1_000));
      long large = measure(tracker, threadId, () -> findRows(matcher, rows, 11_000));
      assertThat(large - small).as(regex).isLessThan(4_096);
      // matches() may allocate per search on some engine paths; re-targeting adds nothing to it.
      long sameInput = measure(tracker, threadId, () -> matchRows(matcher, rows, 10_000, false));
      long retargeted = measure(tracker, threadId, () -> matchRows(matcher, rows, 10_000, true));
      assertThat(retargeted - sameInput).as(regex).isLessThan(4_096);
    }
  }

  private static int findRows(Utf8Matcher matcher, byte[][] rows, int passes) {
    int hits = 0;
    for (int pass = 0; pass < passes; pass++) {
      for (byte[] row : rows) {
        if (matcher.reset(row, 0, row.length).find()) {
          hits += matcher.end(0) - matcher.start(0);
        }
        if (matcher.resetTrusted(row, 0, row.length).find()) {
          hits++;
        }
      }
    }
    return hits;
  }

  private static int matchRows(Utf8Matcher matcher, byte[][] rows, int passes, boolean retarget) {
    int hits = 0;
    for (int pass = 0; pass < passes; pass++) {
      for (byte[] row : rows) {
        if (retarget) {
          matcher.resetTrusted(row, 0, row.length);
        } else {
          matcher.reset();
        }
        if (matcher.matches()) {
          hits++;
        }
      }
    }
    return hits;
  }

  private static String trace(Utf8Matcher matcher) {
    StringBuilder out = new StringBuilder();
    out.append("matches=").append(matcher.matches()).append(groups(matcher));
    matcher.reset();
    out.append(" lookingAt=").append(matcher.lookingAt()).append(groups(matcher));
    matcher.reset();
    out.append(" find=");
    int guard = 0;
    while (matcher.find() && guard++ < 2_000) {
      out.append(groups(matcher));
    }
    return out.toString();
  }

  private static String groups(Utf8Matcher matcher) {
    if (!matcherHasMatch(matcher)) {
      return "";
    }
    StringBuilder out = new StringBuilder("[");
    for (int group = 0; group <= matcher.groupCount(); group++) {
      out.append(matcher.start(group)).append(',').append(matcher.end(group)).append(';');
    }
    return out.append(']').toString();
  }

  private static boolean matcherHasMatch(Utf8Matcher matcher) {
    try {
      matcher.start();
      return true;
    } catch (IllegalStateException e) {
      return false;
    }
  }

  private static long measure(AllocationTracker tracker, long threadId, Runnable operation) {
    long before = tracker.allocatedBytes(threadId);
    operation.run();
    return tracker.allocatedBytes(threadId) - before;
  }

  private static AllocationTracker allocationTracker() {
    try {
      Class<?> managementFactoryClass = Class.forName("java.lang.management.ManagementFactory");
      Object threadBean = managementFactoryClass.getMethod("getThreadMXBean").invoke(null);
      Class<?> allocationBeanClass = Class.forName("com.sun.management.ThreadMXBean");
      Assumptions.assumeTrue(allocationBeanClass.isInstance(threadBean));
      Method supported = allocationBeanClass.getMethod("isThreadAllocatedMemorySupported");
      Method enabled = allocationBeanClass.getMethod("isThreadAllocatedMemoryEnabled");
      Method enable =
          allocationBeanClass.getMethod("setThreadAllocatedMemoryEnabled", boolean.class);
      Method allocated = allocationBeanClass.getMethod("getThreadAllocatedBytes", long.class);
      Assumptions.assumeTrue((boolean) supported.invoke(threadBean));
      if (!(boolean) enabled.invoke(threadBean)) {
        enable.invoke(threadBean, true);
      }
      return new AllocationTracker(threadBean, allocated);
    } catch (ReflectiveOperationException e) {
      Assumptions.abort("thread allocation tracking is unavailable: " + e);
      throw new LinkageError(e.getMessage(), e);
    }
  }

  private record AllocationTracker(Object threadBean, Method allocatedBytesMethod) {
    long allocatedBytes(long threadId) {
      try {
        return (long) allocatedBytesMethod.invoke(threadBean, threadId);
      } catch (ReflectiveOperationException e) {
        throw new LinkageError(e.getMessage(), e);
      }
    }
  }
}
