package com.eddyizm.tempus.ui.dialog;

import com.eddyizm.tempus.R;
import android.content.Context;
import android.graphics.Color;
import android.widget.*;
import androidx.annotation.NonNull;
import androidx.media3.common.util.UnstableApi;
import com.eddyizm.tempus.App;
import com.eddyizm.tempus.subsonic.base.ApiResponse;
import com.eddyizm.tempus.subsonic.models.Child;
import com.eddyizm.tempus.util.PiterfyLibrary;
import com.eddyizm.tempus.util.PiterfyMedia;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.button.MaterialButton;
import org.json.*;
import java.util.*;
import java.util.function.Consumer;
import retrofit2.*;

@UnstableApi
public final class PiterfyDiscoveryDialog {
    private PiterfyDiscoveryDialog() {}
    public static void show(Context context, Consumer<List<Child>> play) {
        LinearLayout content = new LinearLayout(context); content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * context.getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        TextView label = new TextView(context); label.setText(context.getString(R.string.discover_level)); content.addView(label);
        TextView value = new TextView(context); content.addView(value);
        SeekBar exploration = new SeekBar(context); exploration.setMax(100);
        exploration.setProgress(PiterfyLibrary.cached().optInt("exploration",50)); content.addView(exploration);
        TextView status = new TextView(context); status.setText(context.getString(R.string.discover_scale)); content.addView(status);
        MaterialButton refresh = new MaterialButton(context); refresh.setText(context.getString(R.string.discover_find)); content.addView(refresh);
        MaterialButton fresh = new MaterialButton(context); fresh.setText(context.getString(R.string.discover_new_tracks)); content.addView(fresh);
        fresh.setOnClickListener(v -> PiterfyDJDialog.show(context, play, "discover"));
        LinearLayout results = new LinearLayout(context); results.setOrientation(LinearLayout.VERTICAL); content.addView(results);
        // Piterfy: ładowanie, brak propozycji i błąd w jednym wspólnym wyglądzie (PiterfyStateView)
        com.eddyizm.tempus.ui.components.PiterfyStateView stateView = new com.eddyizm.tempus.ui.components.PiterfyStateView(context);
        content.addView(stateView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        java.util.function.Consumer<Throwable> fail = error -> {
            boolean online = !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable();
            stateView.bind(false, false, com.eddyizm.tempus.util.PiterfyErrorExplainer.explain(
                    com.eddyizm.tempus.util.PiterfyErrorExplainer.failureOf(com.eddyizm.tempus.util.PiterfyErrorExplainer.Source.LIST, error, online)),
                    online, com.eddyizm.tempus.util.PiterfyStatePlan.Screen.DISCOVERIES);
            status.setText("");
        };
        ScrollView scroll = new ScrollView(context); scroll.addView(content);
        var dialog = new MaterialAlertDialogBuilder(context).setTitle(context.getString(R.string.discover_title)).setView(scroll).setNegativeButton(context.getString(R.string.dlg_close),null).create();
        Runnable update = () -> value.setText(context.getString(R.string.discover_level_value,exploration.getProgress(),exploration.getProgress()<35?context.getString(R.string.discover_close_taste):exploration.getProgress()>65?context.getString(R.string.discover_new_sounds):context.getString(R.string.discover_balanced)));
        update.run();
        exploration.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar,int progress,boolean user){update.run();}
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){try {PiterfyLibrary.request(new JSONObject().put("action","settings").put("exploration",bar.getProgress()), ignored->status.setText(context.getString(R.string.discover_saved_account)), status::setText);}catch(JSONException ignored){}}
        });
        PiterfyLibrary.refresh(state->{if(dialog.isShowing()){exploration.setProgress(state.optInt("exploration",50));update.run();}});
        refresh.setOnClickListener(v->{
            refresh.setEnabled(false); status.setText(context.getString(R.string.discover_working)); results.removeAllViews();
            stateView.bind(false, true, null, !com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable(), com.eddyizm.tempus.util.PiterfyStatePlan.Screen.DISCOVERIES);
            Call<ApiResponse> call=App.getSubsonicClientInstance(false).getAlbumSongListClient().getRandomSongs(150,null,null);
            dialog.setOnDismissListener(ignored->call.cancel());
            call.enqueue(new Callback<ApiResponse>() {
                public void onFailure(@NonNull Call<ApiResponse> c,@NonNull Throwable error){if(dialog.isShowing()){fail.accept(error);refresh.setEnabled(true);}}
                public void onResponse(@NonNull Call<ApiResponse> c,@NonNull Response<ApiResponse> response){
                    if(!dialog.isShowing())return;
                    var sr=response.body()==null?null:response.body().getSubsonicResponse();
                    if(!response.isSuccessful()||sr==null||sr.getRandomSongs()==null){onFailure(c,new Exception());return;}
                    Map<String,Child> songs=new LinkedHashMap<>(); JSONArray candidates=new JSONArray();
                    try {
                        for(Child song:sr.getRandomSongs().getSongs()) if(!PiterfyMedia.isPodcast(song)){
                            songs.put(song.getId(),song);candidates.put(new JSONObject().put("id",song.getId()).put("artist",song.getArtist()).put("genre",song.getGenre()==null?"":song.getGenre()).put("familiar",song.getPlayCount()!=null&&song.getPlayCount()>0));
                        }
                        PiterfyLibrary.request(new JSONObject().put("action","rank").put("items",candidates), ranked->{
                            if(!dialog.isShowing())return;
                            refresh.setEnabled(true);status.setText(context.getString(R.string.discover_basis));
                            stateView.bind(true, false, null, true, com.eddyizm.tempus.util.PiterfyStatePlan.Screen.DISCOVERIES);
                            JSONArray rows=ranked.optJSONArray("items"); Map<String,String> reasons=new HashMap<>(); if(rows!=null)for(int i=0;i<rows.length();i++)reasons.put(rows.optJSONObject(i).optString("id"),rows.optJSONObject(i).optString("reason")); List<Child> playlist=new ArrayList<>();
                            if(rows!=null)for(int i=0;i<Math.min(20,rows.length());i++){Child song=songs.get(rows.optJSONObject(i).optString("id"));if(song!=null)playlist.add(song);}
                            try {
                                JSONArray seeds=new JSONArray();
                                for(Child song:playlist.subList(0,Math.min(6,playlist.size())))seeds.put(new JSONObject().put("id",song.getId()).put("artist",song.getArtist()).put("title",song.getTitle()).put("genre",song.getGenre()==null?"":song.getGenre()));
                                if(seeds.length()>0)PiterfyLibrary.dj(new JSONObject().put("action","start").put("mode","discover").put("seeds",seeds).put("exploration",exploration.getProgress()),null,null);
                            }catch(JSONException ignored){}
                            if(play!=null&&!playlist.isEmpty()){MaterialButton all=new MaterialButton(context);all.setText(context.getString(R.string.discover_play_all));all.setOnClickListener(b->{com.eddyizm.tempus.service.PiterfyDJSession.markDiscovery(playlist);play.accept(playlist);dialog.dismiss();});results.addView(all);}
                            for(Child song:playlist){
                                TextView title=new TextView(context); title.setText(song.getTitle()+"\n"+song.getArtist());title.setTextSize(15);title.setPadding(0,padding,0,0);results.addView(title); TextView why=new TextView(context);why.setText(reasons.getOrDefault(song.getId(),""));why.setTextSize(12);results.addView(why);
                                LinearLayout controls=new LinearLayout(context);results.addView(controls);
                                for(int vote:new int[]{1,-1}){MaterialButton button=new MaterialButton(context,null,com.google.android.material.R.attr.borderlessButtonStyle);button.setText(vote==1?context.getString(R.string.dj_more_like):context.getString(R.string.dj_less_like));button.setOnClickListener(b->PiterfyFeedback.show(context,song,vote,ignored->{status.setText(context.getString(R.string.discover_vote_saved));button.setEnabled(false);},status::setText));controls.addView(button,new LinearLayout.LayoutParams(0,-2,1));}
                            }
                            if(playlist.isEmpty()){status.setText("");stateView.bind(false,false,null,!com.eddyizm.tempus.util.PiterfyConnectionMonitor.isUnavailable(),com.eddyizm.tempus.util.PiterfyStatePlan.Screen.DISCOVERIES);}
                        },message->{fail.accept(null);refresh.setEnabled(true);});
                    } catch(JSONException error){onFailure(c,error);}
                }
            });
        });
        stateView.setActionListener(action -> { if (action == com.eddyizm.tempus.util.PiterfyStatePlan.Action.RETRY) refresh.performClick(); });
        dialog.show();
    }
}
