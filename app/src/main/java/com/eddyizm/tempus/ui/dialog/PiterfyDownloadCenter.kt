package com.eddyizm.tempus.ui.dialog

import com.eddyizm.tempus.R
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadService
import com.eddyizm.tempus.service.DownloaderService
import com.eddyizm.tempus.util.DownloadUtil
import com.eddyizm.tempus.util.PiterfyLibrary
import com.eddyizm.tempus.util.PiterfyOfflinePolicy
import com.eddyizm.tempus.util.Preferences
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.switchmaterial.SwitchMaterial
import java.util.concurrent.Executors

@UnstableApi
object PiterfyDownloadCenter {
    private val io=Executors.newSingleThreadExecutor()
    @JvmStatic fun show(context:Context){
        fun dp(n:Int)=(n*context.resources.displayMetrics.density).toInt()
        val owner=PiterfyLibrary.account();val main=Handler(Looper.getMainLooper())
        val body=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(24))}
        fun label(text:String)=TextView(context).apply{this.text=text;setPadding(0,dp(8),0,dp(8));body.addView(this)}
        val stats=label(context.getString(R.string.dlc_checking));stats.accessibilityLiveRegion=android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        val notice=label("")
        fun button(title:String,action:()->Unit)=MaterialButton(context,null,com.google.android.material.R.attr.materialButtonOutlinedStyle).apply{text=title;isAllCaps=false;minimumHeight=dp(48);setOnClickListener{action()};body.addView(this)}
        val favorites=SwitchMaterial(context).apply{text=context.getString(R.string.dlc_favorites);isChecked=com.eddyizm.tempus.service.PiterfyFavoriteDownloads.enabled(context);minimumHeight=dp(48);body.addView(this)}
        favorites.setOnCheckedChangeListener{_,enabled->com.eddyizm.tempus.service.PiterfyFavoriteDownloads.setEnabled(context,enabled)}
        label(context.getString(R.string.dlc_favorites_info))
        val favoritesStatus=label(com.eddyizm.tempus.service.PiterfyFavoriteDownloads.status(context))
        button(context.getString(R.string.dlc_check_now)){com.eddyizm.tempus.service.PiterfyFavoriteDownloads.refreshSoon(context);favoritesStatus.text=com.eddyizm.tempus.service.PiterfyFavoriteDownloads.status(context)}
        val pause=button(context.getString(R.string.dlc_pause)){
            if(!DownloadUtil.getDownloadManager(context).downloadsPaused)DownloadService.sendPauseDownloads(context,DownloaderService::class.java,false)
            else if(PiterfyOfflinePolicy.allow(context))DownloadService.sendResumeDownloads(context,DownloaderService::class.java,false)
            else notice.text=context.getString(R.string.dlc_limit_reached_long)
        }
        val cap=button(context.getString(R.string.dlc_limit)){
            val limits=listOf(0L,1L,2L,5L,10L)
            MaterialAlertDialogBuilder(context).setTitle(context.getString(R.string.dlc_limit))
                .setSingleChoiceItems(arrayOf(context.getString(R.string.dlc_no_limit),"1 GB","2 GB","5 GB","10 GB"),limits.indexOf(PiterfyOfflinePolicy.limit(context)/(1024L*1024*1024))){dialog,index->
                    PiterfyOfflinePolicy.setLimit(context,limits[index]*1024L*1024*1024);dialog.dismiss()
                }.show()
        }
        val cleanup=SwitchMaterial(context).apply{text=context.getString(R.string.dlc_cleanup);isChecked=PiterfyOfflinePolicy.cleanupEnabled(context);minimumHeight=dp(48);body.addView(this)}
        cleanup.setOnCheckedChangeListener{_,enabled->PiterfyOfflinePolicy.setCleanup(context,enabled)}
        label(context.getString(R.string.dlc_cleanup_info))
        if(Preferences.getDownloadDirectoryUri()!=null){label(context.getString(R.string.dlc_external));cleanup.isEnabled=false;cap.isEnabled=false}
        val rows=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL};body.addView(rows)
        val scroll=ScrollView(context).apply{addView(body)}
        val dialog=MaterialAlertDialogBuilder(context).setTitle(context.getString(R.string.dlc_title)).setView(scroll).setNegativeButton(context.getString(R.string.dlg_close),null).create()
        val views=linkedMapOf<String,Pair<TextView,LinearProgressIndicator>>()
        var loading=false;var signature=""
        val tick=object:Runnable{
            override fun run(){
                if(!dialog.isShowing||owner!=PiterfyLibrary.account())return
                if(!loading){loading=true;io.execute{
                    try{
                        val manager=DownloadUtil.getDownloadManager(context);val all=mutableListOf<Download>()
                        manager.downloadIndex.getDownloads().use{cursor->while(cursor.moveToNext())all.add(cursor.download)}
                        val shown=(all.filter{it.state!=Download.STATE_COMPLETED}.sortedByDescending{it.updateTimeMs}+all.filter{it.state==Download.STATE_COMPLETED}.sortedByDescending{it.updateTimeMs}.take(10)).take(60)
                        val repository=com.eddyizm.tempus.repository.DownloadRepository()
                        val titles=shown.associate{it.request.id to (repository.getDownload(it.request.id)?.title?:context.getString(R.string.dlc_offline_track))}
                        val bytes=DownloadUtil.getOfflineBytes(context);val paused=manager.downloadsPaused
                        main.post{
                            loading=false;if(!dialog.isShowing||owner!=PiterfyLibrary.account())return@post
                            val favoriteState=com.eddyizm.tempus.service.PiterfyFavoriteDownloads.status(context);if(favoritesStatus.text.toString()!=favoriteState)favoritesStatus.text=favoriteState
                            val pending=all.count{it.state in listOf(Download.STATE_QUEUED,Download.STATE_DOWNLOADING,Download.STATE_STOPPED,Download.STATE_RESTARTING)}
                            stats.text=context.getString(R.string.dlc_stats,all.count{it.state==Download.STATE_COMPLETED},pending,all.count{it.state==Download.STATE_FAILED},Formatter.formatFileSize(context,bytes))
                            pause.text=if(paused)context.getString(R.string.dlc_resume) else context.getString(R.string.dlc_pause)
                            val limit=PiterfyOfflinePolicy.limit(context);cap.text=context.getString(R.string.dlc_limit_value,if(limit==0L)context.getString(R.string.dlc_no_limit_lower) else Formatter.formatFileSize(context,limit))
                            val sig=shown.joinToString{it.request.id+":"+it.state}
                            if(sig!=signature){signature=sig;rows.removeAllViews();views.clear()
                                for(download in shown){
                                    val title=TextView(context).apply{text=titles[download.request.id];textSize=15f;setPadding(0,dp(18),0,dp(4))};rows.addView(title)
                                    val status=TextView(context);rows.addView(status)
                                    val progress=LinearProgressIndicator(context).apply{max=100};rows.addView(progress,LinearLayout.LayoutParams(-1,dp(12)))
                                    views[download.request.id]=status to progress
                                    if(download.state==Download.STATE_FAILED){
                                        val retry=MaterialButton(context).apply{text=context.getString(R.string.dlc_retry);isAllCaps=false;setOnClickListener{
                                            if(!PiterfyOfflinePolicy.allow(context)){notice.text=context.getString(R.string.dlc_limit_reached);return@setOnClickListener}
                                            DownloadService.sendAddDownload(context,DownloaderService::class.java,download.request,false)
                                        }};rows.addView(retry)
                                    }
                                }
                            }
                            for(d in shown){val pair=views[d.request.id]?:continue
                                val state=when(d.state){Download.STATE_COMPLETED->context.getString(R.string.dlc_state_done);Download.STATE_FAILED->(com.eddyizm.tempus.util.PiterfyErrorBus.downloadFailure(d.request.id)?.let{context.getString(com.eddyizm.tempus.R.string.piterfy_err_download_failed_state,context.getString(it.titleRes))}?:context.getString(R.string.dlc_state_failed));Download.STATE_DOWNLOADING->context.getString(R.string.dlc_state_downloading);Download.STATE_REMOVING->context.getString(R.string.dlc_state_removing);Download.STATE_STOPPED->context.getString(R.string.dlc_state_paused);else->if(paused)context.getString(R.string.dlc_state_paused) else context.getString(R.string.dlc_state_queued)}
                                pair.first.text=state+" · "+Formatter.formatFileSize(context,d.bytesDownloaded)+(if(d.percentDownloaded>=0)" · ${d.percentDownloaded.toInt()}%" else "")
                                pair.second.isIndeterminate=d.percentDownloaded<0&&d.state!=Download.STATE_FAILED;pair.second.progress=d.percentDownloaded.toInt().coerceIn(0,100)
                            }
                            if(all.isEmpty())notice.text=context.getString(R.string.dlc_empty)
                        }
                    }catch(_:Exception){main.post{loading=false;if(dialog.isShowing)notice.text=context.getString(R.string.dlc_read_error)}}
                }}
                main.postDelayed(this,2000)
            }
        }
        dialog.setOnDismissListener{main.removeCallbacks(tick)};dialog.show();main.post(tick)
    }
}
