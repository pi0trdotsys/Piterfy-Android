package com.eddyizm.tempus.ui.components;

import com.eddyizm.tempus.R;
import android.content.Context;
import androidx.preference.*;

@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public final class PiterfyPlaybackPreferences {
    private PiterfyPlaybackPreferences(){}
    public static final String FILE="piterfy_playback";
    public static final String CANVAS_KEY="canvas_enabled";
    /** Canvas (animowane tlo pelnego odtwarzacza) jest domyslnie wlaczony. */
    public static boolean isCanvasEnabled(Context context){return context.getSharedPreferences(FILE,0).getBoolean(CANVAS_KEY,true);}
    /** Filmy zamiast animacji; domyslnie wylaczone, bo zuzywaja wiecej baterii i danych. */
    public static final String CANVAS_FILM_KEY="canvas_film";
    public static boolean isCanvasFilm(Context context){return isCanvasEnabled(context)&&context.getSharedPreferences(FILE,0).getBoolean(CANVAS_FILM_KEY,false);}
    /** Bieżąca linijka tekstu na filmie. */
    public static final String CANVAS_LYRICS_KEY="canvas_lyrics";
    public static boolean isCanvasLyrics(Context context){return context.getSharedPreferences(FILE,0).getBoolean(CANVAS_LYRICS_KEY,true);}
    public static void install(PreferenceScreen screen) {
        Context context=screen.getContext();
        var prefs=context.getSharedPreferences("piterfy_playback",0);
        PreferenceCategory category=new com.eddyizm.tempus.util.ClickablePreferenceCategory(context,null);category.setKey("piterfy_playback_preferences");category.setTitle(context.getString(R.string.play_category));category.setOrder(-10);screen.addPreference(category);
        SwitchPreference fade=new SwitchPreference(context);fade.setTitle(context.getString(R.string.play_fade_title));fade.setSummary(context.getString(R.string.play_fade_summary));fade.setPersistent(false);fade.setChecked(prefs.getBoolean("crossfade_enabled",true));category.addPreference(fade);
        SeekBarPreference length=new SeekBarPreference(context);length.setTitle(context.getString(R.string.play_fade_length));length.setMin(1);length.setMax(10);length.setShowSeekBarValue(true);length.setPersistent(false);length.setValue(prefs.getInt("crossfade_seconds",5));length.setEnabled(fade.isChecked());category.addPreference(length);
        fade.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putBoolean("crossfade_enabled",(Boolean)value).apply();length.setEnabled((Boolean)value);return true;});
        length.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putInt("crossfade_seconds",(Integer)value).apply();return true;});
        SwitchPreference dj=new SwitchPreference(context);dj.setTitle(com.eddyizm.tempus.R.string.piterfy_dj_transitions_title);dj.setSummary(com.eddyizm.tempus.R.string.piterfy_dj_transitions_summary);dj.setPersistent(false);dj.setChecked(prefs.getBoolean("dj_transitions_enabled",true));dj.setEnabled(fade.isChecked());category.addPreference(dj);
        dj.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putBoolean("dj_transitions_enabled",(Boolean)value).apply();return true;});
        fade.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putBoolean("crossfade_enabled",(Boolean)value).apply();length.setEnabled((Boolean)value);dj.setEnabled((Boolean)value);return true;});
        SwitchPreference energy=new SwitchPreference(context);energy.setTitle(com.eddyizm.tempus.R.string.piterfy_dj_energy_title);energy.setSummary(com.eddyizm.tempus.R.string.piterfy_dj_energy_summary);energy.setPersistent(false);energy.setChecked(prefs.getBoolean("dj_energy_enabled",true));category.addPreference(energy);
        SwitchPreference wave=new SwitchPreference(context);wave.setTitle(com.eddyizm.tempus.R.string.piterfy_dj_wave_title);wave.setSummary(com.eddyizm.tempus.R.string.piterfy_dj_wave_summary);wave.setPersistent(false);wave.setChecked(prefs.getBoolean("dj_energy_wave",false));wave.setEnabled(energy.isChecked());category.addPreference(wave);
        energy.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean("dj_energy_enabled",(Boolean)value).apply();wave.setEnabled((Boolean)value);return true;});
        wave.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean("dj_energy_wave",(Boolean)value).apply();return true;});
        androidx.preference.ListPreference canvas=new androidx.preference.ListPreference(context);canvas.setKey("piterfy_canvas_mode");canvas.setPersistent(false);canvas.setTitle(R.string.settings_canvas_title);canvas.setDialogTitle(R.string.settings_canvas_title);
        canvas.setEntries(new CharSequence[]{context.getString(R.string.canvas_mode_film),context.getString(R.string.canvas_mode_animation),context.getString(R.string.canvas_mode_off)});canvas.setEntryValues(new CharSequence[]{"film","animation","off"});
        canvas.setValue(isCanvasFilm(context)?"film":isCanvasEnabled(context)?"animation":"off");
        canvas.setSummaryProvider(p->"film".equals(canvas.getValue())?context.getString(R.string.canvas_film_note,canvas.getEntry()):canvas.getEntry());
        SwitchPreference canvasLyrics=new SwitchPreference(context);canvasLyrics.setTitle(R.string.canvas_lyrics_title);canvasLyrics.setSummary(R.string.canvas_lyrics_summary);canvasLyrics.setPersistent(false);canvasLyrics.setChecked(isCanvasLyrics(context));canvasLyrics.setEnabled(isCanvasFilm(context));
        canvasLyrics.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(CANVAS_LYRICS_KEY,(Boolean)value).apply();return true;});
        canvas.setOnPreferenceChangeListener((p,value)->{canvasLyrics.setEnabled("film".equals(value));prefs.edit().putBoolean(CANVAS_KEY,!"off".equals(value)).putBoolean(CANVAS_FILM_KEY,"film".equals(value)).apply();return true;});category.addPreference(canvas);category.addPreference(canvasLyrics);
        // Start i praca bez serwera (wszystkie domyslnie wlaczone): belka stanu, przeskok na pobrane, przygotowanie nastepnych utworow, szkielety
        SwitchPreference banner=new SwitchPreference(context);banner.setTitle(com.eddyizm.tempus.R.string.piterfy_conn_banner_title);banner.setSummary(com.eddyizm.tempus.R.string.piterfy_conn_banner_summary);banner.setPersistent(false);banner.setChecked(prefs.getBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.BANNER,true));category.addPreference(banner);
        banner.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.BANNER,(Boolean)value).apply();com.eddyizm.tempus.util.PiterfyConnectionMonitor.refreshBanner();return true;});
        SwitchPreference autoOffline=new SwitchPreference(context);autoOffline.setTitle(com.eddyizm.tempus.R.string.piterfy_auto_offline_title);autoOffline.setSummary(com.eddyizm.tempus.R.string.piterfy_auto_offline_summary);autoOffline.setPersistent(false);autoOffline.setChecked(prefs.getBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.AUTO_OFFLINE,true));category.addPreference(autoOffline);
        autoOffline.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.AUTO_OFFLINE,(Boolean)value).apply();return true;});
        SwitchPreference prefetch=new SwitchPreference(context);prefetch.setTitle(com.eddyizm.tempus.R.string.piterfy_prefetch_title);prefetch.setSummary(com.eddyizm.tempus.R.string.piterfy_prefetch_summary);prefetch.setPersistent(false);prefetch.setChecked(prefs.getBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.PREFETCH,true));category.addPreference(prefetch);
        prefetch.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.PREFETCH,(Boolean)value).apply();com.eddyizm.tempus.service.QueuePreloader.INSTANCE.cancel();return true;});
        SwitchPreference skeletons=new SwitchPreference(context);skeletons.setTitle(com.eddyizm.tempus.R.string.piterfy_skeletons_title);skeletons.setSummary(com.eddyizm.tempus.R.string.piterfy_skeletons_summary);skeletons.setPersistent(false);skeletons.setChecked(prefs.getBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.SKELETONS,true));category.addPreference(skeletons);
        skeletons.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(com.eddyizm.tempus.util.PiterfyConnectionPrefs.SKELETONS,(Boolean)value).apply();return true;});
        SwitchPreference adSkip=new SwitchPreference(context);adSkip.setTitle(com.eddyizm.tempus.R.string.piterfy_adskip_title);adSkip.setSummary(com.eddyizm.tempus.R.string.piterfy_adskip_summary);adSkip.setPersistent(false);adSkip.setChecked(prefs.getBoolean(com.eddyizm.tempus.util.PiterfyAdSkipPrefs.ENABLED,true));category.addPreference(adSkip);
        adSkip.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(com.eddyizm.tempus.util.PiterfyAdSkipPrefs.ENABLED,(Boolean)value).apply();return true;});
        SwitchPreference introOutro=new SwitchPreference(context);introOutro.setTitle(com.eddyizm.tempus.R.string.piterfy_adskip_intro_title);introOutro.setSummary(com.eddyizm.tempus.R.string.piterfy_adskip_intro_summary);introOutro.setPersistent(false);introOutro.setChecked(prefs.getBoolean(com.eddyizm.tempus.util.PiterfyAdSkipPrefs.INTRO_OUTRO,false));category.addPreference(introOutro);
        introOutro.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(com.eddyizm.tempus.util.PiterfyAdSkipPrefs.INTRO_OUTRO,(Boolean)value).apply();return true;});
        Preference skippedTotal=new Preference(context);skippedTotal.setTitle(com.eddyizm.tempus.R.string.piterfy_adskip_total_title);skippedTotal.setSelectable(false);skippedTotal.setPersistent(false);
        kotlin.Pair<Integer,Integer> parts=com.eddyizm.tempus.util.PiterfyAdSkipPlan.totalParts(com.eddyizm.tempus.util.PiterfyAdSkipPrefs.totalSkippedMs(context));
        skippedTotal.setSummary(parts.getFirst()==0&&parts.getSecond()==0?context.getString(com.eddyizm.tempus.R.string.piterfy_adskip_total_none):parts.getFirst()==0?context.getString(com.eddyizm.tempus.R.string.piterfy_adskip_total_minutes,parts.getSecond()):context.getString(com.eddyizm.tempus.R.string.piterfy_adskip_total_hours,parts.getFirst(),parts.getSecond()));
        category.addPreference(skippedTotal);
        SwitchPreference seekBack=new SwitchPreference(context);seekBack.setTitle(com.eddyizm.tempus.R.string.piterfy_seekback_title);seekBack.setSummary(com.eddyizm.tempus.R.string.piterfy_seekback_summary);seekBack.setPersistent(false);seekBack.setChecked(prefs.getBoolean(com.eddyizm.tempus.util.PiterfySeekBackHub.ENABLED_KEY,true));category.addPreference(seekBack);
        seekBack.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(com.eddyizm.tempus.util.PiterfySeekBackHub.ENABLED_KEY,(Boolean)value).apply();return true;});
        Preference discover=new Preference(context);discover.setTitle(context.getString(R.string.play_discover_title));discover.setSummary(context.getString(R.string.play_discover_summary));discover.setOnPreferenceClickListener(p->{com.eddyizm.tempus.ui.dialog.PiterfyDiscoveryDialog.show(context,null);return true;});category.addPreference(discover);
    }
}
