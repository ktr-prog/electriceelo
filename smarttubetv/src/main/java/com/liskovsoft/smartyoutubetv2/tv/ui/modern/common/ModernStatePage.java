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
        // the logo / thin line / then, the same in both: lines of text in one size and a row under them
        box.addView(headline(context, d));
        View rule = new View(context);
        rule.setBackgroundColor(0x55FFFFFF);
        android.widget.LinearLayout.LayoutParams rp = new android.widget.LinearLayout.LayoutParams((int) (56 * d), Math.max(1, (int) (2 * d)));
        // in the middle between the logo and the letters under it: the text's line has room above its letters (its font's ascent over
        // the capitals, and the font padding), taken off the gap under the line
        rp.topMargin = (int) (22 * d);
        // every line of text below one height (the line with an icon too, the code's row too): the gaps between them all the same
        final int lineH;
        {
            android.graphics.Paint tp = new android.graphics.Paint();
            tp.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, textSp, context.getResources().getDisplayMetrics()));
            tp.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
            android.graphics.Rect cap = new android.graphics.Rect();
            tp.getTextBounds("H", 0, 1, cap);
            android.graphics.Paint.FontMetricsInt fm = tp.getFontMetricsInt();
            int fontH = fm.bottom - fm.top;
            int iconH = (int) (textSp * 1.15f * context.getResources().getDisplayMetrics().scaledDensity);
            lineH = Math.max(fontH, iconH);
            // over the capitals of the first line: half what the line has more than its font, the font's own room over the capitals
            int above = (lineH - fontH) / 2 + (-fm.top + cap.top);
            rp.bottomMargin = Math.max(0, (int) (22 * d) - above);
        }
        final int gap = (int) (8 * d);
        box.addView(rule, rp);
        // what takes the focus from the sidebar (see focus): the refresh button; nothing on the connected page
        android.widget.LinearLayout actions = new android.widget.LinearLayout(context);
        actions.setId(R.id.modern_state_actions);
        actions.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        actions.setGravity(android.view.Gravity.CENTER);

        if (data.connected()) {
            // "(tick) Mit dem Handy verbunden" / the phone's name / "Videos einfach vom Handy aus schicken."
            box.addView(withIcon(context, line(context, d, null, textSp, 0xE6FFFFFF), "# Mit dem Handy verbunden.",
                    R.drawable.modern_ic_check_circle_big, textSp), fixed(lineH, 0));
            if (data.device() != null) {
                TextView device = line(context, d, data.device(), textSp, 0xFFFFFFFF);
                device.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                box.addView(device, fixed(lineH, gap));
            }
            // nothing to press here: right from the sidebar goes on to the top bar's first button (the download button)
            View forward = new View(context);
            forward.setFocusable(true);
            forward.setOnFocusChangeListener((v, has) -> {
                if (!has) return;
                View target = v.getRootView().findViewById(R.id.modern_top_bar_search);
                if (target != null && target.isShown()) target.requestFocus();
            });
            actions.addView(forward, new android.widget.LinearLayout.LayoutParams(1, 1));
            box.addView(actions, lineParams(d, 0));
            return page;
        }

        // "Über (cast) mit dem Handy verbinden" / "oder den Code" / (code) (refresh) / "eingeben."
        box.addView(withIcon(context, line(context, d, null, textSp, 0xE6FFFFFF), "Über # mit dem Handy verbinden",
                R.drawable.icon_cast, textSp), fixed(lineH, 0));
        box.addView(line(context, d, "oder den Code", textSp, 0xE6FFFFFF), fixed(lineH, gap));

        android.widget.LinearLayout codeRow = new android.widget.LinearLayout(context);
        codeRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        codeRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        // the code: text, not a button (as big as the lines around it, a touch apart)
        TextView code = line(context, d, data.code(), textSp, 0xFFFFFFFF);
        code.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        code.setLetterSpacing(0.08f);
        codeRow.addView(code);
        // beside it, small: a new code (only on a press: the code stays as long as it's there)
        ImageView refresh = new ImageView(context);
        refresh.setImageResource(R.drawable.modern_ic_refresh);
        refresh.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = (int) (8 * d);
        refresh.setPadding(pad, pad, pad, pad);
        refresh.setBackground(focusCircle(d));
        refresh.setFocusable(true);
        refresh.setContentDescription("Neuer Code");
        refresh.setOnClickListener(v -> {
            v.animate().cancel();
            v.setRotation(0f);
            v.animate().rotation(360f).setDuration(500).start();
            data.onAction();
        });
        // left: back to the sidebar (not up to the buttons of the top bar, the nearest by the screen's geometry)
        refresh.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    com.liskovsoft.smartyoutubetv2.tv.ui.modern.widgets.ModernNavRail r = findRail(v.getRootView());
                    if (r != null) r.focusSelected();
                }
                return true;
            }
            // down: nowhere (the page has nothing under it); up: the search box
            return keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN;
        });
        android.widget.LinearLayout.LayoutParams fp = new android.widget.LinearLayout.LayoutParams((int) (40 * d), (int) (40 * d));
        fp.setMarginStart((int) (16 * d));
        actions.addView(refresh, fp);
        // the button (40 dp) doesn't make the row taller than a line: it reaches over it, above and below
        codeRow.setClipChildren(false);
        box.setClipChildren(false);         // (the line's own bounds would cut the button too: it's the row's parent that clips it)
        box.setClipToPadding(false);
        android.widget.LinearLayout.LayoutParams ap = new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, (int) (40 * d));
        ap.topMargin = ap.bottomMargin = (lineH - (int) (40 * d)) / 2;
        codeRow.addView(actions, ap);
        android.widget.LinearLayout.LayoutParams cp = fixed(lineH, gap);
        // the code in the middle of the lines (the button beside it sticks out on the right): a centered child is moved by its whole
        // margin, so half the button and its gap (measured in the emulator: with the whole, the code stood right of the middle)
        cp.setMarginStart((int) (28 * d));
        box.addView(codeRow, cp);
        // "eingeben." a touch higher: under the code (no letters below the line there) it looked lower than the other lines. Its
        // bounds may reach over the button sticking out under the code's row: nothing is cut (nothing clips there, see above)
        box.addView(line(context, d, "eingeben.", textSp, 0xE6FFFFFF), fixed(lineH, gap - (int) (4 * d)));
        return page;
    }

    /** the line's text with the icon in place of "#", in the middle of the text's height */
    private static TextView withIcon(Context context, TextView t, String text, int iconRes, int textSp) {
        android.text.SpannableString s = new android.text.SpannableString(text);
        android.graphics.drawable.Drawable icon = androidx.core.content.ContextCompat.getDrawable(context, iconRes);
        int at = text.indexOf('#');
        if (icon != null && at >= 0) {
            icon = icon.mutate();
            int size = (int) (textSp * 1.15f * context.getResources().getDisplayMetrics().scaledDensity);
            icon.setBounds(0, 0, size, size);
            // centered on the middle of the capitals (as the eye sees the line), not on the line's whole height (ImageSpan's
            // ALIGN_CENTER puts it too high, the font's room above the capitals counted)
            s.setSpan(new CapCenterIcon(icon), at, at + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        t.setText(s);
        return t;
    }

    /** an icon in a line of text, its middle on the middle of the small letters; the line's height left as the text makes it */
    private static final class CapCenterIcon extends android.text.style.ReplacementSpan {
        private final android.graphics.drawable.Drawable mIcon;
        private final android.graphics.Rect mCap = new android.graphics.Rect();

        CapCenterIcon(android.graphics.drawable.Drawable icon) {
            mIcon = icon;
        }

        @Override
        public int getSize(@androidx.annotation.NonNull android.graphics.Paint paint, CharSequence text, int start, int end,
                           android.graphics.Paint.FontMetricsInt fm) {
            return mIcon.getBounds().width();
        }

        @Override
        public void draw(@androidx.annotation.NonNull android.graphics.Canvas canvas, CharSequence text, int start, int end, float x,
                         int top, int y, int bottom, @androidx.annotation.NonNull android.graphics.Paint paint) {
            // the middle of the small letters (CSS "middle"): the line is mostly small letters, on the capitals' middle the icon
            // looked too high
            paint.getTextBounds("x", 0, 1, mCap);
            float mid = y - mCap.height() / 2f;
            canvas.save();
            canvas.translate(x, mid - mIcon.getBounds().height() / 2f);
            mIcon.draw(canvas);
            canvas.restore();
        }
    }

    /** a small round button: faint, lit with a white ring while it has the focus; always a circle (whatever the view's shape) */
    private static android.graphics.drawable.Drawable focusCircle(float d) {
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[] {android.R.attr.state_focused}, new Circle(0x4DFFFFFF, 0xE6FFFFFF, 2 * d));
        s.addState(new int[] {}, new Circle(0x26FFFFFF, 0, 0));
        return s;
    }

    /** a circle in the middle of the bounds, as wide as their smaller side */
    private static final class Circle extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint mFill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint mRing = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final float mRingWidth;

        Circle(int fill, int ring, float ringWidth) {
            mFill.setColor(fill);
            mRing.setColor(ring);
            mRing.setStyle(android.graphics.Paint.Style.STROKE);
            mRing.setStrokeWidth(ringWidth);
            mRingWidth = ringWidth;
        }

        @Override
        public void draw(@androidx.annotation.NonNull android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            float r = Math.min(b.width(), b.height()) / 2f;
            canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), r, mFill);
            if (mRingWidth > 0) {
                canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), r - mRingWidth / 2f, mRing);
            }
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable android.graphics.ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    /** the logo at the top (where "Dein YouTube. Deine Regeln." was) */
    private static View headline(Context context, float d) {
        return logo(context, d, 40);
    }

    /** the logo, so high (dp), as wide as it is */
    public static android.widget.ImageView logo(Context context, float d, int heightDp) {
        android.widget.ImageView v = new android.widget.ImageView(context);
        v.setImageResource(R.drawable.ee_logo_music);
        v.setAdjustViewBounds(true);
        v.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        v.setFocusable(false);
        v.setMinimumHeight((int) (heightDp * d));
        v.setMaxHeight((int) (heightDp * d));
        v.setLayoutParams(new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                (int) (heightDp * d)));
        return v;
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
        t.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        t.setGravity(android.view.Gravity.CENTER);
        t.setShadowLayer(12 * d, 0, 0, 0xAA000000);
        return t;
    }

    /** a line of the page: its height fixed (see lineH), so far from the one before */
    private static android.widget.LinearLayout.LayoutParams fixed(int height, int top) {
        android.widget.LinearLayout.LayoutParams p = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, height);
        p.topMargin = top;
        return p;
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
        return actions != null && actions.getChildCount() > 0 && actions.getChildAt(0).requestFocus();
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
