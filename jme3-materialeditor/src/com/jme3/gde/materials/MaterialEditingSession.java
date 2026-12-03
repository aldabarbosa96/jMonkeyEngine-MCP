package com.jme3.gde.materials;

/** Controls of one open material tab. All calls are on the Swing event thread. */
public interface MaterialEditingSession {
    String revision();
    boolean immediate();
    String view();
    void configure(String view, Boolean immediate);
}
