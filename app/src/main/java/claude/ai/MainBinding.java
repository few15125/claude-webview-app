package claude.ai;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

public final class MainBinding {
    public final View rootView;
    public final ViewGroup container;

    private MainBinding(View rootView, ViewGroup container) {
        this.rootView = rootView;
        this.container = container;
    }

    public View getRoot() {
        return this.rootView;
    }

    public ViewGroup getContainer() {
        return this.container;
    }

    public static MainBinding inflate(LayoutInflater inflater) {
        return inflate(inflater, null, false);
    }

    public static MainBinding inflate(LayoutInflater inflater, ViewGroup parent, boolean attachToParent) {
        View root = inflater.inflate(R.layout.activity_main, parent, false);
        if (attachToParent && parent != null) {
            parent.addView(root);
        }
        return bind(root);
    }

    public static MainBinding bind(View rootView) {
        if (rootView == null) {
            throw new NullPointerException("rootView cannot be null");
        }
        ViewGroup targetContainer = (rootView instanceof ViewGroup) ? (ViewGroup) rootView : null;
        return new MainBinding(rootView, targetContainer);
    }

    @SuppressWarnings("unchecked")
    public static <T extends View> T findChildViewById(View root, int id) {
        if (root == null) {
            return null;
        }
        return (T) root.findViewById(id);
    }
}
