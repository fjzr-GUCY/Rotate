package com.still.app;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * A compact numeric field. Commits on IME "done" or focus loss, clamps to the
 * allowed window, and never fights the slider: while it holds focus it refuses
 * outside updates.
 */
public final class NumField extends EditText {

    public interface OnCommit {
        void onCommit(float value);
    }

    private DecimalFormat format;
    private float value;
    private float min, max;
    private boolean syncing;
    private OnCommit listener;

    public NumField(Context c, int decimals, float min, float max, float initial) {
        super(c);
        this.min = min;
        this.max = max;
        this.value = Motion.clamp(initial, min, max);

        format = buildFormat(decimals);

        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.6f);
        setTypeface(Theme.mono());
        setTextColor(Theme.TEXT);
        setGravity(Gravity.CENTER);
        setIncludeFontPadding(false);
        setSingleLine(true);
        setPadding(Theme.dp(2), 0, Theme.dp(2), 0);
        setBackground(plate());
        setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        setImeOptions(EditorInfo.IME_ACTION_DONE);
        setSelectAllOnFocus(true);
        setText(format.format(value));

        setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    commitAndHide();
                    return true;
                }
                return false;
            }
        });
    }

    private DecimalFormat buildFormat(int decimals) {
        StringBuilder pattern = new StringBuilder(decimals == 0 ? "0" : "0.");
        for (int i = 0; i < decimals; i++) pattern.append('0');
        return new DecimalFormat(pattern.toString(), new DecimalFormatSymbols(Locale.US));
    }

    /** Re-scale the same field for a different unit or window. */
    public void configure(int decimals, float min, float max) {
        this.format = buildFormat(decimals);
        this.min = min;
        this.max = max;
        this.value = Motion.clamp(value, min, max);
        if (!isFocused()) syncText();
    }

    private GradientDrawable plate() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x14FFFFFF);
        g.setCornerRadius(Theme.dpf(8f));
        g.setStroke(Math.max(1, Theme.dp(0.7f)), 0x1FFFFFFF);
        return g;
    }

    public void setOnCommit(OnCommit l) {
        listener = l;
    }

    public float getValue() {
        return value;
    }

    public void setValue(float v, boolean notify) {
        float c = Motion.clamp(v, min, max);
        boolean changed = Math.abs(c - value) > 1e-9f;
        value = c;
        // Follow reality even when focused: a stale read-out once held focus was
        // exactly the bug where pinch kept zooming while the box froze.
        if (changed || !isFocused()) syncText();
        if (changed && notify && listener != null) listener.onCommit(value);
    }

    private void syncText() {
        syncing = true;
        setText(format.format(value));
        setSelection(getText().length());
        syncing = false;
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, Rect previous) {
        super.onFocusChanged(focused, direction, previous);
        if (!focused) commit();
    }

    private void commitAndHide() {
        commit();
        InputMethodManager imm = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(getWindowToken(), 0);
        clearFocus();
    }

    private void commit() {
        if (syncing) return;
        String raw = getText().toString().trim()
                .replace("×", "").replace("°", "").replace("+", "").replace(",", ".");
        float parsed;
        try {
            parsed = Float.parseFloat(raw);
        } catch (NumberFormatException e) {
            syncText();
            return;
        }
        float c = Motion.clamp(parsed, min, max);
        boolean changed = Math.abs(c - value) > 1e-9f;
        value = c;
        syncText();
        if (changed && listener != null) listener.onCommit(value);
    }

    public void commitNow() {
        commit();
    }
}
