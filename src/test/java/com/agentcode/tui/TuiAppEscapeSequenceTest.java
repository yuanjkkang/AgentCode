package com.agentcode.tui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TuiAppEscapeSequenceTest {
  @Test
  void bracketPrefixIsNotACompleteEscapeSequence() {
    assertFalse(TuiInputParser.isCompleteEscapeSequence("\033["));
  }

  @Test
  void recognizesKeyboardAndMouseEscapeSequences() {
    assertTrue(TuiInputParser.isCompleteEscapeSequence("\033[A"));
    assertTrue(TuiInputParser.isCompleteEscapeSequence("\033[5~"));
    assertTrue(TuiInputParser.isCompleteEscapeSequence("\033[1;5B"));
    assertTrue(TuiInputParser.isCompleteEscapeSequence("\033[<64;10;5M"));
    assertTrue(TuiInputParser.isCompleteEscapeSequence("\033[64;10;5M"));
    assertFalse(TuiInputParser.isCompleteEscapeSequence("\033[<97;82"));
    assertTrue(TuiInputParser.isCompleteEscapeSequence("\033[<97;82;15M"));
    assertFalse(TuiInputParser.isCompleteEscapeSequence("\033[M`"));
    assertTrue(TuiInputParser.isCompleteEscapeSequence("\033[M`!!"));
  }

  @Test
  void parsesMouseWheelAcrossSupportedProtocols() {
    assertEquals(-3, TuiInputParser.parseMouseScroll("\033[<64;10;5M"));
    assertEquals(3, TuiInputParser.parseMouseScroll("\033[<65;10;5M"));
    assertEquals(-3, TuiInputParser.parseMouseScroll("\033[M`!!"));
    assertEquals(-3, TuiInputParser.parseMouseScroll("\033[64;10;5M"));
    assertEquals(3, TuiInputParser.parseMouseScroll("\033[<97;82;15M"));
    assertEquals(3, TuiInputParser.parseMouseScroll("\033[97;82;15M"));
  }
}
