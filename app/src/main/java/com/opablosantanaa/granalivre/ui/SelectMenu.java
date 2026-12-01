package com.opablosantanaa.granalivre.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.ListPopupWindow;
import androidx.core.content.ContextCompat;

import com.opablosantanaa.granalivre.R;

import java.util.List;
import java.util.function.IntConsumer;

public final class SelectMenu {
    private SelectMenu() {}

    public static void show(TextView anchor, List<String> labels, int selected, IntConsumer onPick) {
        Context context = anchor.getContext();
        String chosen = context.getString(R.string.select_chosen);
        ListPopupWindow popup = new ListPopupWindow(context);
        popup.setAnchorView(anchor);
        popup.setModal(true);
        popup.setBackgroundDrawable(ContextCompat.getDrawable(context, R.drawable.bg_select_menu));
        popup.setWidth(anchor.getWidth());
        popup.setVerticalOffset(Math.round(6 * context.getResources().getDisplayMetrics().density));
        popup.setAdapter(new ArrayAdapter<String>(context, R.layout.item_select_option, labels) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View row = convertView != null ? convertView
                        : LayoutInflater.from(context).inflate(R.layout.item_select_option, parent, false);
                boolean on = position == selected;
                TextView name = row.findViewById(R.id.name);
                name.setText(labels.get(position));
                row.setActivated(on);
                row.findViewById(R.id.check).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
                row.setContentDescription(on ? labels.get(position) + ", " + chosen : labels.get(position));
                return row;
            }
        });
        popup.setOnItemClickListener((parent, view, position, id) -> {
            popup.dismiss();
            if (position != selected) onPick.accept(position);
        });
        popup.setOnDismissListener(() -> anchor.setActivated(false));
        anchor.setActivated(true);
        popup.show();
        if (popup.getListView() != null) {
            popup.getListView().setDivider(null);
            popup.getListView().setSelection(Math.max(0, selected));
        }
    }
}
