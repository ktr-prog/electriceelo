package com.liskovsoft.smartyoutubetv2.common.app.models.errors;

import android.content.Context;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.YTSignInPresenter;

public class SignInError implements ErrorFragmentData {
    private final Context mContext;

    public SignInError(Context context) {
        mContext = context;
    }

    // Electric Eel (Oma & Opa): never "sign in" or "can't load content": a calm note, and it's loaded again (see BrowsePresenter)
    @Override
    public void onAction() {
        com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter.instance(mContext).refresh(false);
    }

    @Override
    public String getMessage() {
        return "Hier kommt gleich etwas …\nEs wird von selbst nochmal geladen.";
    }

    @Override
    public String getActionText() {
        return "Jetzt nochmal laden";
    }
}
