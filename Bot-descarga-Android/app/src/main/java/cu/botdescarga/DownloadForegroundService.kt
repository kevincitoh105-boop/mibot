package cu.botdescarga
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class DownloadForegroundService : Service() {
 companion object {
  const val ACTION_START="cu.botdescarga.START"; const val ACTION_UPDATE="cu.botdescarga.UPDATE"; const val ACTION_STOP="cu.botdescarga.STOP"
  const val ACTION_PAUSE="cu.botdescarga.PAUSE"; const val ACTION_RESUME="cu.botdescarga.RESUME"; const val ACTION_CANCEL="cu.botdescarga.CANCEL"
  private const val CHANNEL="bot_descarga_progress"; private const val ID=7401
  fun update(c:Context,file:String,bytes:Long,total:Long,speed:Long,done:Int,count:Int,isPaused:Boolean) {
   val i=Intent(c,DownloadForegroundService::class.java).setAction(ACTION_UPDATE).putExtra("file",file).putExtra("bytes",bytes).putExtra("total",total).putExtra("speed",speed).putExtra("done",done).putExtra("count",count).putExtra("paused",isPaused)
   if(Build.VERSION.SDK_INT>=26)c.startForegroundService(i) else c.startService(i)
  }
 }
 override fun onBind(intent:Intent?):IBinder?=null
 override fun onCreate(){super.onCreate();if(Build.VERSION.SDK_INT>=26){val nm=getSystemService(NOTIFICATION_SERVICE) as NotificationManager;nm.createNotificationChannel(NotificationChannel(CHANNEL,"Progreso de descargas",NotificationManager.IMPORTANCE_LOW))}}
 override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int {
  when(i?.action){
   ACTION_PAUSE->{MainActivity.manualPaused.set(true);MainActivity.paused.set(true);startForeground(ID,build("Descarga pausada",0,0,0,0,0,true))}
   ACTION_RESUME->{MainActivity.manualPaused.set(false);MainActivity.paused.set(false);startForeground(ID,build("Reanudando…",0,0,0,0,0,false))}
   ACTION_CANCEL->{MainActivity.cancelled.set(true);MainActivity.manualPaused.set(false);MainActivity.paused.set(false);startForeground(ID,build("Cancelando lote…",0,0,0,0,0,false))}
   ACTION_STOP->{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY}
   ACTION_UPDATE->{startForeground(ID,build(i.getStringExtra("file")?:"Descargando",i.getLongExtra("bytes",0),i.getLongExtra("total",0),i.getLongExtra("speed",0),i.getIntExtra("done",0),i.getIntExtra("count",0),i.getBooleanExtra("paused",false)))}
   else->startForeground(ID,build("Preparando descargas",0,0,0,0,0,false))
  };return START_NOT_STICKY
 }
 private fun action(label:String,act:String,req:Int):Notification.Action {val pi=PendingIntent.getService(this,req,Intent(this,DownloadForegroundService::class.java).setAction(act),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE);return Notification.Action.Builder(0,label,pi).build()}
 private fun build(file:String,bytes:Long,total:Long,speed:Long,done:Int,count:Int,paused:Boolean):Notification {
  val pct=if(total>0)(bytes*100/total).toInt().coerceIn(0,100) else 0
  val b=if(Build.VERSION.SDK_INT>=26)Notification.Builder(this,CHANNEL) else Notification.Builder(this)
  b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(if(paused)"Descarga pausada" else "Bot descarga · $pct%")
   .setContentText("$file · $done/$count · ${bytes/1024} KB · ${speed/1024} KB/s")
   .setOnlyAlertOnce(true).setOngoing(!MainActivity.cancelled.get()).setCategory(Notification.CATEGORY_PROGRESS)
   .setProgress(if(total>0)100 else 0,pct,total<=0)
   .addAction(if(paused)action("Reanudar",ACTION_RESUME,2) else action("Pausar",ACTION_PAUSE,1)).addAction(action("Cancelar",ACTION_CANCEL,3))
  return b.build()
 }
}