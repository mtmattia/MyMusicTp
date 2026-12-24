package com.cappielloantonio.tempo.helper.recyclerview;

import android.view.View;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.cappielloantonio.tempo.ui.tv.TvUtil;

public class CustomLinearSnapHelper extends LinearSnapHelper {
    @Override
    public void attachToRecyclerView(@Nullable RecyclerView recyclerView) {
        // Su TV è il focus a scorrere: l'aggancio riporterebbe la lista indietro tagliando l'elemento scelto
        if (recyclerView != null && TvUtil.isTv(recyclerView.getContext())) return;
        super.attachToRecyclerView(recyclerView);
    }

    @Override
    public View findSnapView(RecyclerView.LayoutManager layoutManager) {
        if (layoutManager instanceof LinearLayoutManager) {
            LinearLayoutManager linearLayoutManager = (LinearLayoutManager) layoutManager;
            if (!needToDoSnap(linearLayoutManager)) {
                return null;
            }
        }
        return super.findSnapView(layoutManager);
    }

    public boolean needToDoSnap(LinearLayoutManager linearLayoutManager) {
        return linearLayoutManager.findFirstCompletelyVisibleItemPosition() != 0 && linearLayoutManager.findLastCompletelyVisibleItemPosition() != linearLayoutManager.getItemCount() - 1;
    }
}