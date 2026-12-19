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

    /** how far the Verbinden page's block goes up to stand at the sidebar's height: measured once, then the same for every page */
    private static Float sAlignY;

    /**
     * Electric Eel (Oma & Opa): the first page: "Dein YouTube. Deine Regeln." and how to connect the phone (the cast symbol, the code);
     * connected: a tick and "Verbunden". At the sidebar entries' height, measured once (not again at each layout: it jumped when the
     * sidebar opened and when the screen came back).
     */
    private static View createConnect(Context context, com.liskovsoft.smartyoutubetv2.common.offline.ConnectPage data) {
        float d = context.getResources().getDisplayMetrics().density;
        android.widget.FrameLayout page = new android.widget.FrameLayout(context);
        page.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.widget.LinearLayout box = new android.widget.LinearLayout(context);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        android.widget.FrameLayout.LayoutParams boxParams = new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER);
        page.addView(box, boxParams);
        if (sAlignY != null) {
            box.setTranslationY(sAlignY);
        } else {
            // the first time: measured before it's drawn (no jump seen), then kept
            page.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    if (sAlignY != null) {
                        box.setTranslationY(sAlignY);
                        page.getViewTreeObserver().removeOnPreDrawListener(this);
                        return true;
                    }
                    com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail rail = findRail(page.getRootView());
                    if (rail != null && !rail.isExpanded() && box.getHeight() > 0) {
                        int target = rail.getEntriesCenterOnScreen();
                        if (target >= 0) {
                            int[] loc = new int[2];
                            box.getLocationOnScreen(loc);
                            float y = box.getTranslationY() + target - (loc[1] + box.getHeight() / 2f);
                            sAlignY = y;
                            box.setTranslationY(y);
                            page.getViewTreeObserver().removeOnPreDrawListener(this);
                        }
                    }
                    return true;
                }
            });
        }

        final int textSp = 24;
        if (data.connected()) {
            box.addView(headline(context, d), lineParams(d, 0));
            ImageView icon = new ImageView(context);
            icon.setImageResource(R.drawable.modern_ic_check_circle_big);
            android.widget.LinearLayout.LayoutParams ip = new android.widget.LinearLayout.LayoutParams((int) (56 * d), (int) (56 * d));
            ip.topMargin = (int) (34 * d);
            box.addView(icon, ip);
            TextView title = line(context, d, "Verbunden", 30, 0xFFFFFFFF);
            title.setFocusable(true);
            title.setBackground(focusPill(d));
            title.setPadding((int) (24 * d), (int) (6 * d), (int) (24 * d), (int) (6 * d));
            android.widget.LinearLayout actions = new android.widget.LinearLayout(context);
            actions.setId(R.id.modern_state_actions);
            actions.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            actions.addView(title);
            box.addView(actions, lineParams(d, 12));
            if (data.device() != null) {
                box.addView(line(context, d, data.device(), 18, 0xB3FFFFFF), lineParams(d, 6));
            }
            return page;
        }

        // "Dein YouTube. Deine Regeln." / thin line / "Über (cast) mit dem Handy verbinden" / "oder den Code" / (code) / "eingeben."
        box.addView(headline(context, d), lineParams(d, 0));
        View rule = new View(context);
        rule.setBackgroundColor(0x55FFFFFF);
        android.widget.LinearLayout.LayoutParams rp = new android.widget.LinearLayout.LayoutParams((int) (56 * d), Math.max(1, (int) (2 * d)));
        rp.topMargin = (int) (22 * d);
        rp.bottomMargin = (int) (22 * d);
        box.addView(rule, rp);

        TextView how = line(context, d, null, textSp, 0xE6FFFFFF);
        android.text.SpannableString text = new android.text.SpannableString("Über # mit dem Handy verbinden");
        android.graphics.drawable.Drawable cast = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.icon_cast);
        if (cast != null) {
            int size = (int) (textSp * 1.15f * context.getResources().getDisplayMetrics().scaledDensity);
            cast.setBounds(0, 0, size, size);
            // the symbol in the middle of the text's height (Android 10 and later; before: on its line)
            int align = android.os.Build.VERSION.SDK_INT >= 29 ? android.text.style.DynamicDrawableSpan.ALIGN_CENTER
                    : android.text.style.DynamicDrawableSpan.ALIGN_BASELINE;
            text.setSpan(new android.text.style.ImageSpan(cast, align), 5, 6, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        how.setText(text);
        box.addView(how, lineParams(d, 0));
        box.addView(line(context, d, "oder den Code", textSp, 0xE6FFFFFF), lineParams(d, 4));

        // what takes the focus when you go right from the sidebar (as on the other pages): the code; OK: a new one
        android.widget.LinearLayout actions = new android.widget.LinearLayout(context);
        actions.setId(R.id.modern_state_actions);
        actions.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        TextView code = new TextView(context);
        code.setText(data.code());
        code.setTextColor(0xFFFFFFFF);
        code.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 32);
        code.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        code.setLetterSpacing(0.1f);
        code.setGravity(android.view.Gravity.CENTER);
        code.setBackground(focusPill(d));
        code.setPadding((int) (24 * d), (int) (6 * d), (int) (24 * d), (int) (6 * d));
        code.setFocusable(true);
        code.setOnClickListener(v -> data.onAction());
        actions.addView(code);
        box.addView(actions, lineParams(d, 12));
        box.addView(line(context, d, "eingeben.", textSp, 0xE6FFFFFF), lineParams(d, 12));
        return page;
    }

    /** "Dein YouTube. Deine Regeln." */
    private static TextView headline(Context context, float d) {
        TextView t = new TextView(context);
        t.setText("Dein YouTube. Deine Regeln.");
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 38);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        t.setLetterSpacing(-0.01f);
        t.setGravity(android.view.Gravity.CENTER);
        t.setShadowLayer(16 * d, 0, 0, 0xAA000000);
        return t;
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
        if (text != null) t.setText(text);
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
