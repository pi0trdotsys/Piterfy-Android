package com.eddyizm.tempus.ui.components;

import android.content.Context;
import androidx.preference.*;

@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public final class PiterfyPlaybackPreferences {
    private PiterfyPlaybackPreferences(){}
    public static final String FILE="piterfy_playback";
    public static final String CANVAS_KEY="canvas_enabled";
    /** Canvas (animowane tlo pelnego odtwarzacza) jest domyslnie wlaczony. */
    public static boolean isCanvasEnabled(Context context){return context.getSharedPreferences(FILE,0).getBoolean(CANVAS_KEY,true);}
    public static void install(PreferenceScreen screen) {
        Context context=screen.getContext();
        var prefs=context.getSharedPreferences("piterfy_playback",0);
        PreferenceCategory category=new com.eddyizm.tempus.util.ClickablePreferenceCategory(context,null);category.setKey("piterfy_playback_preferences");category.setTitle("Piterfy · odtwarzanie i odkrywanie");category.setOrder(-10);screen.addPreference(category);
        SwitchPreference fade=new SwitchPreference(context);fade.setTitle("Płynne przejścia");fade.setSummary("Następny utwór zaczyna grać pod wyciszanym końcem poprzedniego. Muzyka odtwarzana na tym telefonie.");fade.setPersistent(false);fade.setChecked(prefs.getBoolean("crossfade_enabled",true));category.addPreference(fade);
        SeekBarPreference length=new SeekBarPreference(context);length.setTitle("Długość przejścia · sekundy");length.setMin(1);length.setMax(10);length.setShowSeekBarValue(true);length.setPersistent(false);length.setValue(prefs.getInt("crossfade_seconds",5));length.setEnabled(fade.isChecked());category.addPreference(length);
        fade.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putBoolean("crossfade_enabled",(Boolean)value).apply();length.setEnabled((Boolean)value);return true;});
        length.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putInt("crossfade_seconds",(Integer)value).apply();return true;});
        SwitchPreference dj=new SwitchPreference(context);dj.setTitle(com.eddyizm.tempus.R.string.piterfy_dj_transitions_title);dj.setSummary(com.eddyizm.tempus.R.string.piterfy_dj_transitions_summary);dj.setPersistent(false);dj.setChecked(prefs.getBoolean("dj_transitions_enabled",true));dj.setEnabled(fade.isChecked());category.addPreference(dj);
        dj.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putBoolean("dj_transitions_enabled",(Boolean)value).apply();return true;});
        fade.setOnPreferenceChangeListener((p,value)->{com.eddyizm.tempus.service.PiterfyCrossfade.cancelActive();prefs.edit().putBoolean("crossfade_enabled",(Boolean)value).apply();length.setEnabled((Boolean)value);dj.setEnabled((Boolean)value);return true;});
        SwitchPreference energy=new SwitchPreference(context);energy.setTitle(com.eddyizm.tempus.R.string.piterfy_dj_energy_title);energy.setSummary(com.eddyizm.tempus.R.string.piterfy_dj_energy_summary);energy.setPersistent(false);energy.setChecked(prefs.getBoolean("dj_energy_enabled",true));category.addPreference(energy);
        SwitchPreference wave=new SwitchPreference(context);wave.setTitle(com.eddyizm.tempus.R.string.piterfy_dj_wave_title);wave.setSummary(com.eddyizm.tempus.R.string.piterfy_dj_wave_summary);wave.setPersistent(false);wave.setChecked(prefs.getBoolean("dj_energy_wave",false));wave.setEnabled(energy.isChecked());category.addPreference(wave);
        energy.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean("dj_energy_enabled",(Boolean)value).apply();wave.setEnabled((Boolean)value);return true;});
        wave.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean("dj_energy_wave",(Boolean)value).apply();return true;});
        SwitchPreference canvas=new SwitchPreference(context);canvas.setTitle(com.eddyizm.tempus.R.string.settings_canvas_title);canvas.setSummary(com.eddyizm.tempus.R.string.settings_canvas_summary);canvas.setPersistent(false);canvas.setChecked(isCanvasEnabled(context));canvas.setOnPreferenceChangeListener((p,value)->{prefs.edit().putBoolean(CANVAS_KEY,(Boolean)value).apply();return true;});category.addPreference(canvas);
        Preference discover=new Preference(context);discover.setTitle("Odkrywaj · dopasuj swój gust");discover.setSummary("Więcej / mniej takich i poziom eksperymentowania");discover.setOnPreferenceClickListener(p->{com.eddyizm.tempus.ui.dialog.PiterfyDiscoveryDialog.show(context,null);return true;});category.addPreference(discover);
    }
}
