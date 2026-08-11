package com.mewcode.tui.tea;

public record KeyPressMessage(Key key, String text) implements Message {
}
