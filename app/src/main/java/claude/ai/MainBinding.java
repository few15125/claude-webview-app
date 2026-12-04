package claude.ai;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

public final class MainBinding {
    public final LinearLayout rootView;

    private MainBinding(LinearLayout rootView) {
        this.rootView = rootView;
    }

    public LinearLayout getRoot() {
        return this.rootView;
    }

    public static MainBinding inflate(LayoutInflater inflater) {
        return inflate(inflater, null, false);
    }

    public static MainBinding inflate(LayoutInflater inflater, ViewGroup parent, boolean attachToParent) {
        // R.layout.activity_main adalah resource ID layout (misalnya R.layout.activity_main)
        View root = inflater.inflate(R.layout.activity_main, parent, false);
        if (attachToParent && parent != null) {
            parent.addView(root);
        }
        return bind(root);
    }

    public static MainBinding bind(View rootView) {
        return new MainBinding((LinearLayout) rootView);
    }

    @SuppressWarnings("unchecked")
    private static <T extends View> T findChildViewById(View root, int id) {
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = group.getChildAt(i).findViewById(id);
                if (found != null) {
                    return (T) found;
                }
            }
        }
        return null;
    }
}

