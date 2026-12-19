package com.lemon.yingshi.tv;

import android.view.*;
import android.widget.*;

/** Local URL keyboard; hardware keyboards and paste remain available. */
final class AddressInput extends LinearLayout {
    final MainActivity a;
    final EditText input;
    /** Optional name field shown above {@link #input}; shares keyboard + QR with the address. */
    final EditText nameInput;
    boolean upper;
    final LinearLayout keys;
    final TextView error;
    /** Field that receives on-screen keyboard / QR input. */
    private EditText activeTarget;

    AddressInput(MainActivity host, String hint, String value) {
        this(host, hint, value, false);
    }

    AddressInput(MainActivity host, String hint, String value, boolean allowMultiline) {
        this(host, hint, value, allowMultiline, null, null);
    }

    /**
     * @param nameHint when non-null, shows a name field above the address; both share one keyboard
     *     and one QR button (QR fills the focused field, defaulting to address).
     */
    AddressInput(
            MainActivity host,
            String hint,
            String value,
            boolean allowMultiline,
            String nameHint,
            String nameValue) {
        super(host);
        a = host;
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);

        if (nameHint != null) {
            TextView nameLabel = a.text("名称", 12.5f, 0xa8ebebf5);
            nameLabel.setPadding(0, 0, 0, a.dp(6));
            addView(nameLabel);
            nameInput = buildField(nameHint, nameValue == null ? "" : nameValue, false);
            nameInput.setTag("maccms-name-input");
            addView(
                    nameInput,
                    new LinearLayout.LayoutParams(
                            -1,
                            a.isTvDevice()
                                    ? ViewGroup.LayoutParams.WRAP_CONTENT
                                    : a.dp(48)));
            TextView urlLabel = a.text("服务器地址", 12.5f, 0xa8ebebf5);
            urlLabel.setPadding(0, a.dp(12), 0, a.dp(6));
            addView(urlLabel);
        } else {
            nameInput = null;
        }

        input = buildField(hint, value, allowMultiline);
        input.setTag("address-input");
        error = a.text("", 12, 0xffffb4ad);
        // MacCMS form: QR opens phone admin portal. Other forms: remote text fill.
        View inputRow =
                nameHint != null
                        ? TvQrInputHelper.wrapMacCmsAdmin(
                                a,
                                input,
                                () -> error.setText(""),
                                () -> activeTarget != null ? activeTarget : input)
                        : TvQrInputHelper.wrap(
                                a,
                                input,
                                hint != null && hint.contains("wallpaper")
                                        ? "壁纸图片地址"
                                        : "配置地址（支持多行）",
                                allowMultiline,
                                false,
                                false,
                                () -> error.setText(""),
                                () -> activeTarget != null ? activeTarget : input);
        addView(
                inputRow,
                new LinearLayout.LayoutParams(
                        -1,
                        (a.isTvDevice() || allowMultiline)
                                ? ViewGroup.LayoutParams.WRAP_CONTENT
                                : a.dp(48)));
        input.setLongClickable(!a.isTvDevice());
        input.setTextIsSelectable(!a.isTvDevice());
        if (nameInput != null) {
            nameInput.setLongClickable(!a.isTvDevice());
            nameInput.setTextIsSelectable(!a.isTvDevice());
            if (a.isTvDevice()) TvQrInputHelper.adaptEditTextForTv(a, nameInput);
        }
        addView(error);
        keys = a.vertical();
        addView(keys);
        activeTarget = input;
        wireFocusTracking();
        rebuild(allowMultiline);
    }

    private EditText buildField(String hint, String value, boolean allowMultiline) {
        EditText field = new EditText(a);
        if (allowMultiline) {
            field.setSingleLine(false);
            field.setMinLines(1);
            field.setMaxLines(4);
            field.setInputType(
                    android.text.InputType.TYPE_CLASS_TEXT
                            | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                            | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        } else {
            field.setSingleLine(true);
            field.setInputType(17);
        }
        field.setTextSize(16);
        field.setTextColor(MainActivity.WHITE);
        field.setHintTextColor(MainActivity.MUTED);
        field.setHint(hint);
        UiCompat.setShowSoftInputOnFocus(field, !a.isTvDevice());
        field.setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10));
        field.setBackground(a.bg(0xff36363e, 16));
        field.setOnFocusChangeListener(
                (v, f) -> {
                    if (f) activeTarget = field;
                    FocusMotion.style(
                            a,
                            field,
                            f,
                            0xff36363e,
                            0xff41414a,
                            16,
                            MainActivity.WHITE,
                            MainActivity.WHITE,
                            true,
                            1.005f);
                });
        field.setText(value);
        field.setSelection(field.length());
        return field;
    }

    private void wireFocusTracking() {
        // Keep activeTarget in sync even if focus style listener is replaced later.
        View.OnFocusChangeListener nameFocus = nameInput == null ? null : nameInput.getOnFocusChangeListener();
        View.OnFocusChangeListener urlFocus = input.getOnFocusChangeListener();
        if (nameInput != null) {
            nameInput.setOnFocusChangeListener(
                    (v, f) -> {
                        if (f) activeTarget = nameInput;
                        if (nameFocus != null) nameFocus.onFocusChange(v, f);
                    });
        }
        input.setOnFocusChangeListener(
                (v, f) -> {
                    if (f) activeTarget = input;
                    if (urlFocus != null) urlFocus.onFocusChange(v, f);
                });
    }

    private EditText target() {
        if (activeTarget != null && activeTarget.isAttachedToWindow()) return activeTarget;
        return input;
    }

    String value() {
        return input.getText().toString().trim();
    }

    void setValue(String text) {
        input.setText(text == null ? "" : text);
        error.setText("");
    }

    String nameValue() {
        if (nameInput == null) return "";
        return nameInput.getText().toString().trim();
    }

    void invalid(String message) {
        error.setText(message);
        input.requestFocus();
        activeTarget = input;
    }

    void insert(String text) {
        EditText field = target();
        int x = Math.max(0, field.getSelectionStart()), y = Math.max(0, field.getSelectionEnd());
        field.getText().replace(Math.min(x, y), Math.max(x, y), text);
        error.setText("");
    }

    void rebuild() {
        rebuild(false);
    }

    void rebuild(boolean allowMultiline) {
        keys.removeAllViews();
        // Phone uses the system keyboard; hide assist chips (https:// / 换行 / 删除 / 清空 / 粘贴).
        if (!a.isTvDevice()) {
            keys.setVisibility(GONE);
            return;
        }
        keys.setVisibility(VISIBLE);
        String chars =
                upper
                        ? "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:/.-_?=&%#+@"
                        : "abcdefghijklmnopqrstuvwxyz0123456789:/.-_?=&%#+@";
        for (int i = 0; i < chars.length(); i += 12) {
            LinearLayout row = a.row();
            keys.addView(row);
            for (int j = i; j < Math.min(chars.length(), i + 12); j++) {
                String c = chars.substring(j, j + 1);
                key(row, c, () -> insert(c));
            }
        }
        LinearLayout row = a.row();
        keys.addView(row);
        key(
                row,
                "大小写",
                () -> {
                    upper = !upper;
                    rebuild(allowMultiline);
                    keys.getChildAt(0).requestFocus();
                });
        key(row, "https://", () -> insert("https://"));
        if (allowMultiline) {
            key(row, "换行", () -> insert("\n"));
        }
        key(
                row,
                "删除",
                () -> {
                    EditText field = target();
                    int pos = Math.max(0, field.getSelectionStart());
                    if (pos > 0) field.getText().delete(pos - 1, pos);
                });
        key(row, "清空", () -> target().setText(""));
    }

    void key(LinearLayout row, String label, Runnable action) {
        Button button = a.button(label, "address-key:" + label, action);
        button.setTextSize(12);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(a.dp(2), 0, a.dp(2), 0);
        button.setBackground(a.bg(0xff37373f, 12));
        button.setOnFocusChangeListener(
                (v, f) -> {
                    FocusMotion.style(
                            a,
                            button,
                            f,
                            0xff37373f,
                            MainActivity.WHITE,
                            12,
                            MainActivity.WHITE,
                            MainActivity.DARK,
                            false,
                            1.02f);
                });
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, a.dp(32), 1);
        size.setMargins(a.dp(2), a.dp(2), a.dp(2), a.dp(2));
        row.addView(button, size);
    }
}
