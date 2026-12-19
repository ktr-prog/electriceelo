package com.liskovsoft.smartyoutubetv2.common.app.models.errors;

import android.content.Context;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;
import com.liskovsoft.smartyoutubetv2.common.utils.ErrorMessages;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

public class CategoryEmptyError implements ErrorFragmentData {
    private final Context mContext;
    private final Throwable mError;

    public CategoryEmptyError(Context context, @Nullable Throwable error) {
        mContext = context;
        mError = error;
    }

    @Nullable
    public Throwable getError() {
        return mError;
    }

    // Electric Eel (Oma & Opa): never "sign in" or "can't load content": a calm note, and it's loaded again (see BrowsePresenter)
    @Override
    public void onAction() {
        com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.instance(mContext).refresh(false);
    }

    @Override
    public String getMessage() {
        if (mContext != null) {
            return "Hier kommt gleich etwas …\nEs wird von selbst nochmal geladen.";
        }
        String result = mContext.getString(R.string.msg_cant_load_content);

        // Its request failed: why, and the server's host, e.g. "HTTP 429 (www.youtube.com)" (see ErrorMessages#describe), after the
        // first line ("Can't load content. refused (www.youtube.com)"). A line of its own cut the last of what to check (the classic
        // skin shows 7 lines under the image, see ErrorDialogFragment) and moved the centered image up.
        if (ErrorMessages.isNullResult(mError)) {
            if (ErrorMessages.isEmptyResult(mError)) {
                return result;
            }

            String reason = ErrorMessages.describe(mError);
            int firstLineEnd = result.indexOf('\n');

            return firstLineEnd >= 0 ? result.substring(0, firstLineEnd) + " " + reason + result.substring(firstLineEnd)
                    : result + " " + reason;
        }

        if (mError != null) {
            String className = mError.getClass().getSimpleName();
            // Why and from which host first: the stack trace named a host only when a message had its URL
            result = String.format("%s\n%s: %s", ErrorMessages.describe(mError), className, Utils.getStackTraceAsString(mError));
            //result = mError.getMessage();
        }
        return result;
    }

    @Override
    public String getActionText() {
        return "Jetzt nochmal laden";
    }
}
