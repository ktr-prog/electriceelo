package com.liskovsoft.smartyoutubetv2.tv.ui.modern.common;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.errors.CategoryEmptyError;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.SignInError;
import com.liskovsoft.smartyoutubetv2.common.app.models.errors.UpdateFoundData;
import com.liskovsoft.smartyoutubetv2.common.utils.ErrorMessages;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.UpdateChangelog;

/**
 * Empty, error and sign in states of a page, built from the error data of the presenters:<br/>
 * - nothing to show (no error, or an empty result): "Nothing found" and "Try again"<br/>
 * - load error: "Can't load content", the tips, the error in one line, "Try again" (and "Sign in" for auth errors)<br/>
 * - sign in needed: the reason and "Sign in"<br/>
 * - update found (the pinned Update section): "Install update" at the top, the version and its changes under it (createUpdate)
 */
public final class ModernStatePage {
    private ModernStatePage() {
    }

    /**
     * @param retry loads the page again, null to hide "Try again"
     */
    public static View create(Context context, ViewGroup parent, ErrorFragmentData data, @Nullable Runnable retry) {
        if (data instanceof UpdateFoundData) {
            return createUpdate(context, parent, (UpdateFoundData) data);
        }

        if (data instanceof com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage) {
            return createConnect(context, (com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage) data);
        }

        View page = LayoutInflater.from(context).inflate(R.layout.modern_state, parent, false);
        ImageView icon = page.findViewById(R.id.modern_state_icon);
        TextView title = page.findViewById(R.id.modern_state_title);
        TextView text = page.findViewById(R.id.modern_state_text);
        TextView details = page.findViewById(R.id.modern_state_details);
        ViewGroup actions = page.findViewById(R.id.modern_state_actions);

        if (data instanceof SignInError) {
            icon.setImageResource(R.drawable.modern_ic_account_circle);
            title.setText(data.getMessage());
            addAction(actions, data.getActionText(), data::onAction);
        } else if (data instanceof CategoryEmptyError && isEmpty(((CategoryEmptyError) data).getError())) {
            icon.setImageResource(R.drawable.modern_ic_video_library);
            title.setText(R.string.nothing_found);
            addAction(actions, retry != null ? context.getString(R.string.modern_try_again) : null, retry);
        } else if (data instanceof CategoryEmptyError) {
            Throwable error = ((CategoryEmptyError) data).getError();
            // Info icon upside down: exclamation mark in a circle
            icon.setImageResource(R.drawable.modern_ic_info);
            icon.setRotation(180);
            // First line: the title, the other lines: what to check
            String[] message = context.getString(R.string.msg_cant_load_content).split("\n", 2);
            title.setText(trimEnd(message[0]));
            setText(text, message.length > 1 ? message[1] : null);
            // Why, and the server's host when its request failed, e.g. "HTTP 429 (www.youtube.com)" (see ErrorMessages#describe)
            String described = ErrorMessages.describe(error);
            setText(details, described != null && !described.equals(error.getMessage()) ? described
                    : String.format("%s: %s", error.getClass().getSimpleName(), error.getMessage()));
            addAction(actions, retry != null ? context.getString(R.string.modern_try_again) : null, retry);
            addAction(actions, data.getActionText(), data::onAction);
        } else {
            icon.setImageResource(R.drawable.modern_ic_info);
            title.setText(data.getMessage());
            addAction(actions, data.getActionText(), data::onAction);
        }

        if (text.getText().length() == 0) {
            text.setVisibility(View.GONE);
        }

        if (details.getText().length() == 0) {
            details.setVisibility(View.GONE);
        }

        if (actions.getChildCount() == 0) {
            actions.setVisibility(View.GONE);
        }

        return page;
    }

    /**
     * The pinned Update section: Install update at the top, the version and its changes under it, left-justified, the changes
     * scrolled (see UpdateChangelog)
     */
    private static View createUpdate(Context context, ViewGroup parent, UpdateFoundData data) {
        View page = LayoutInflater.from(context).inflate(R.layout.modern_state_update, parent, false);
        TextView title = page.findViewById(R.id.modern_state_title);
        TextView text = page.findViewById(R.id.modern_state_text);
        ScrollView scroll = page.findViewById(R.id.modern_state_scroll);
        ViewGroup actions = page.findViewById(R.id.modern_state_actions);

        title.setText(data.getTitle());
        UpdateChangelog.setChanges(text, data.getChangesByVersion());
        View button = addAction(actions, data.getActionText(), data::onAction);

        if (button != null) {
            // Its start where the version's is: not the gap that parts the buttons of a centered row
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) button.getLayoutParams();
            params.setMarginStart(0);
            button.setLayoutParams(params);
        }

        UpdateChangelog.setupScroll(scroll, button);

        return page;
    }

    /**
     * Electric Eel (Oma & Opa): the first page, in the middle only "Mit dem Handy verbinden" and the code, big; connected: a tick and
     * "Verbunden"
     */
    private static View createConnect(Context context, com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage data) {
        float d = context.getResources().getDisplayMetrics().density;
        android.widget.FrameLayout page = new android.widget.FrameLayout(context);
        page.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.widget.LinearLayout box = new android.widget.LinearLayout(context);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        // centered on the screen's height, as the sidebar's entries (the page itself starts below the top bar)
        android.widget.FrameLayout.LayoutParams boxParams = new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER);
        boxParams.bottomMargin = context.getResources().getDimensionPixelSize(R.dimen.modern_first_shelf_y);
        page.addView(box, boxParams);
        // lined up with the sidebar's entries exactly (their middle on the screen), whatever the margins above
        // (only while the page is shown; the rail looked for once: a walk of the whole window at each layout made it stutter)
        com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail[] rail = {null};
        android.view.ViewTreeObserver.OnGlobalLayoutListener alignToRail = () -> {
            if (rail[0] == null) rail[0] = findRail(page.getRootView());
            alignWithRail(rail[0], box);
        };
        page.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                v.getViewTreeObserver().addOnGlobalLayoutListener(alignToRail);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnGlobalLayoutListener(alignToRail);
            }
        });

        if (data.connected()) {
            ImageView icon = new ImageView(context);
            icon.setImageResource(R.drawable.modern_ic_check_circle_big);
            icon.setAlpha(0.9f);
            box.addView(icon, new android.widget.LinearLayout.LayoutParams((int) (72 * d), (int) (72 * d)));
        }

        // what takes the focus when you go right from the sidebar (as on the other pages): the code, or "Verbunden"
        android.widget.LinearLayout actions = new android.widget.LinearLayout(context);
        actions.setId(R.id.modern_state_actions);
        actions.setOrientation(android.widget.LinearLayout.VERTICAL);
        actions.setGravity(android.view.Gravity.CENTER_HORIZONTAL);

        // one sentence over four lines, the same size and weight: "Über (cast) mit dem Handy verbinden / oder Code / (code) / eingeben und
        // die Party kann beginnen!"
        final int textSp = 30;
        TextView title = new TextView(context);
        if (data.connected()) {
            title.setText("Verbunden");
        } else {
            android.text.SpannableString text = new android.text.SpannableString("Über # mit dem Handy verbinden");
            // the symbol in the middle of the text's height (Android 10 and later; before: on its line)
            android.graphics.drawable.Drawable cast = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.icon_cast);
            if (cast != null) {
                int size = (int) (textSp * 1.1f * context.getResources().getDisplayMetrics().scaledDensity);
                cast.setBounds(0, 0, size, size);
                int align = android.os.Build.VERSION.SDK_INT >= 29 ? android.text.style.DynamicDrawableSpan.ALIGN_CENTER
                        : android.text.style.DynamicDrawableSpan.ALIGN_BASELINE;
                text.setSpan(new android.text.style.ImageSpan(cast, align), 5, 6,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            title.setText(text);
        }
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSp);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        title.setGravity(android.view.Gravity.CENTER);
        title.setShadowLayer(12 * d, 0, 0, 0xAA000000);
        android.widget.LinearLayout.LayoutParams tp = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = data.connected() ? (int) (20 * d) : 0;
        box.addView(title, tp);
        if (!data.connected()) {
            // "Mit dem Handy verbinden" / "oder Code" / the code / "und die Party kann beginnen"
            box.addView(line(context, d, "oder den Code", textSp, 0xFFFFFFFF), lineParams(d, 14));
        }
        box.addView(actions, new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        if (!data.connected()) {
            box.addView(line(context, d, "eingeben.", textSp, 0xFFFFFFFF), lineParams(d, 14));
        }

        if (!data.connected()) {
            TextView code = new TextView(context);
            code.setText(data.code());
            code.setTextColor(0xFFFFFFFF);
            code.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 36);
            code.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            code.setLetterSpacing(0.12f);
            code.setGravity(android.view.Gravity.CENTER);
            code.setShadowLayer(16 * d, 0, 0, 0xAA000000);
            code.setBackground(focusPill(d));
            code.setPadding((int) (26 * d), (int) (8 * d), (int) (26 * d), (int) (8 * d));
            code.setFocusable(true);
            code.setOnClickListener(v -> data.onAction());   // OK: a new code
            android.widget.LinearLayout.LayoutParams cp = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = (int) (10 * d);
            actions.addView(code, cp);
        } else if (data.device() != null) {
            TextView device = new TextView(context);
            device.setText(data.device());
            device.setTextColor(0xB3FFFFFF);
            device.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
            device.setGravity(android.view.Gravity.CENTER);
            android.widget.LinearLayout.LayoutParams dp = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            dp.topMargin = (int) (8 * d);
            box.addView(device, dp);
        }
        if (data.connected()) {
            // the focus goes onto the tick's line, faintly lit
            title.setFocusable(true);
            title.setBackground(focusPill(d));
            title.setPadding((int) (24 * d), (int) (6 * d), (int) (24 * d), (int) (6 * d));
            box.removeView(title);
            actions.addView(title, 0, tp);
        }
        return page;
    }

    private static void alignWithRail(@androidx.annotation.Nullable com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail rail,
                                      View box) {
        // only with the sidebar closed: open, its entries move (the page then went up at a slant, not only to the right as the others)
        if (rail == null || box.getHeight() == 0 || rail.isExpanded()) return;
        int target = rail.getEntriesCenterOnScreen();
        if (target < 0) return;
        int[] loc = new int[2];
        box.getLocationOnScreen(loc);
        int center = loc[1] + box.getHeight() / 2;      // with its translation
        int diff = target - center;
        if (Math.abs(diff) > 2) {
            box.setTranslationY(box.getTranslationY() + diff);
        }
    }

    @androidx.annotation.Nullable
    private static com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail findRail(View v) {
        if (v instanceof com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail) {
            return (com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail r = findRail(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private static TextView line(Context context, float d, String text, int sp, int color) {
        TextView t = new TextView(context);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        t.setGravity(android.view.Gravity.CENTER);
        t.setShadowLayer(12 * d, 0, 0, 0xAA000000);
        return t;
    }

    private static android.widget.LinearLayout.LayoutParams lineParams(float d, int topDp) {
        android.widget.LinearLayout.LayoutParams p = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = (int) (topDp * d);
        return p;
    }

    /** a soft pill, lit brighter (with a thin white ring) while it has the focus */
    private static android.graphics.drawable.Drawable focusPill(float d) {
        android.graphics.drawable.GradientDrawable normal = new android.graphics.drawable.GradientDrawable();
        normal.setColor(0x26FFFFFF);
        normal.setCornerRadius(24 * d);
        android.graphics.drawable.GradientDrawable focused = new android.graphics.drawable.GradientDrawable();
        focused.setColor(0x4DFFFFFF);
        focused.setCornerRadius(24 * d);
        focused.setStroke((int) (2 * d), 0xE6FFFFFF);
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[] {android.R.attr.state_focused}, focused);
        s.addState(new int[] {}, normal);
        return s;
    }

    /**
     * @return true if the page has an action and it took the focus
     */
    public static boolean focus(View page) {
        ViewGroup actions = page.findViewById(R.id.modern_state_actions);
        return actions.getChildCount() > 0 && actions.getChildAt(0).requestFocus();
    }

    private static boolean isEmpty(@Nullable Throwable error) {
        // Not one whose request failed: that one says why (see ErrorMessages#isEmptyResult)
        return error == null || ErrorMessages.isEmptyResult(error);
    }

    /**
     * @return the button, null when there's no action
     */
    @Nullable
    private static View addAction(ViewGroup actions, @Nullable String label, @Nullable Runnable action) {
        if (TextUtils.isEmpty(label) || action == null) {
            return null;
        }

        TextView button = (TextView) LayoutInflater.from(actions.getContext()).inflate(R.layout.modern_state_action, actions, false);
        button.setText(ModernText.sentenceCase(label));
        button.setOnClickListener(v -> action.run());
        actions.addView(button);
        return button;
    }

    private static void setText(TextView view, @Nullable String text) {
        if (!TextUtils.isEmpty(text)) {
            view.setText(text);
        }
    }

    private static String trimEnd(String title) {
        return title.endsWith(".") ? title.substring(0, title.length() - 1) : title;
    }
}
