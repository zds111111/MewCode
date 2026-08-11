package com.mewcode.tui.tea;

public interface Model {
    Command init();

    UpdateResult update(Message message);

    String view();

    /**
     * 返回输入光标所在的视图行（从 0 开始）。返回负数表示将光标留在视图末尾。
     */
    default int cursorRow() {
        return -1;
    }

    /**
     * 返回输入光标所在行内的终端列（从 0 开始）。
     */
    default int cursorColumn() {
        return 0;
    }

    /**
     * 返回动态视图裁剪时应保持可见的逻辑行。默认跟随输入光标。
     */
    default int viewportAnchorRow() {
        return cursorRow();
    }

    /**
     * 流式输出期间隐藏终端光标，避免输入光标在重绘中闪烁。
     */
    default boolean hideCursor() {
        return false;
    }

    default String dumpHistory() {
        return "";
    }
}
