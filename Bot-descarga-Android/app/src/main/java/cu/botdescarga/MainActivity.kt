package cu.botdescarga

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Environment
import android.net.TrafficStats
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.Gravity
import android.widget.*
import android.graphics.Color
import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlin.concurrent.thread

class MainActivity : Activity() {
    data class Site(val label:String, val base:String)
    private val sites = listOf(
        Site("Moodle INSTEC", "https://moodle.instec.cu"),
        Site("EVA UMCC Posgrado", "https://eva.umcc.cu/posgrado")
    )
    private var selected = 0
    private lateinit var status:TextView
    private lateinit var links:EditText
    private lateinit var accountButton:Button
    private lateinit var siteButton:Button
    private lateinit var monitorText:TextView
    private lateinit var monitorProgress:ProgressBar
    @Volatile private var monitorDone=0
    @Volatile private var monitorTotal=0
    @Volatile private var monitorFile=""
    @Volatile private var monitorBytes=0L
    @Volatile private var monitorExpected=0L
    @Volatile private var monitorSpeed=0L
    private val sessions = mutableMapOf<Int, MutableList<Cookie>>()
    private val prefs by lazy { getSharedPreferences("botdescarga_secure", Context.MODE_PRIVATE) }
    private val alias = "BotDescargaAES"
    private var lastRx=-1L
    private var lastRxTime=System.nanoTime()

    private val client:OkHttpClient by lazy {
        OkHttpClient.Builder().cookieJar(object:CookieJar {
            override fun saveFromResponse(url:HttpUrl,cookies:List<Cookie>) {
                val idx=sites.indexOfFirst { url.host==it.base.toHttpUrl().host }
                if(idx>=0) synchronized(sessions){
                    // Moodle puede rotar MoodleSession en el POST de autenticación.
                    // distinctBy conservaba la cookie antigua (primera), invalidando la sesión.
                    val latest=(sessions[idx].orEmpty()+cookies)
                    sessions[idx]=latest.groupBy { it.name+"|"+it.domain+"|"+it.path }
                        .values.map { it.last() }.toMutableList()
                }
            }
            override fun loadForRequest(url:HttpUrl):List<Cookie> {
                val idx=sites.indexOfFirst { url.host==it.base.toHttpUrl().host }
                return synchronized(sessions){sessions[idx].orEmpty().filter{it.matches(url)}}
            }
        }).connectTimeout(30,TimeUnit.SECONDS).readTimeout(45,TimeUnit.SECONDS)
          .followRedirects(true).followSslRedirects(true).build()
    }

    override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState); render() }
    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()
    private fun makeButton(text:String,action:()->Unit)=Button(this).apply{this.text=text;setOnClickListener{action()}}
    private fun label(text:String,size:Float=16f)=TextView(this).apply{this.text=text;textSize=size;setTextColor(Color.WHITE);setPadding(dp(8),dp(8),dp(8),dp(8))}
    private val navy=Color.rgb(8,22,34)
    private val panel=Color.rgb(17,39,55)
    private val teal=Color.rgb(36,190,177)
    private val gold=Color.rgb(238,185,83)
    private fun card():LinearLayout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(14),dp(16),dp(14));background=android.graphics.drawable.GradientDrawable().apply{setColor(panel);cornerRadius=dp(18).toFloat();setStroke(dp(1),Color.rgb(36,69,83))}}
    private fun styledButton(text:String,fill:Int,action:()->Unit)=Button(this).apply{this.text=text;setTextColor(Color.rgb(7,24,34));textSize=14f;isAllCaps=false;background=android.graphics.drawable.GradientDrawable().apply{setColor(fill);cornerRadius=dp(13).toFloat()};setOnClickListener{action()}}
    private fun render() {
        window.statusBarColor=Color.rgb(7,16,27)
        window.navigationBarColor=Color.rgb(7,16,27)
        if(Build.VERSION.SDK_INT>= Build.VERSION_CODES.M){
            window.decorView.systemUiVisibility=0
        }
        val bg=Color.rgb(7,16,27)
        val surface=Color.rgb(17,29,44)
        val surface2=Color.rgb(23,39,56)
        val accent=Color.rgb(64,211,190)
        val muted=Color.rgb(151,171,190)
        val scroll=ScrollView(this).apply{setBackgroundColor(bg);clipToPadding=false}
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(20),dp(20),dp(28))}
        scroll.addView(root)
        fun panel():LinearLayout=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(18),dp(18),dp(18))
            background=android.graphics.drawable.GradientDrawable().apply{setColor(surface);cornerRadius=dp(22).toFloat();setStroke(dp(1),Color.rgb(34,52,70))}
        }
        fun heading(value:String)=TextView(this).apply{text=value;textSize=12f;letterSpacing=.11f;setTextColor(accent);setTypeface(null,android.graphics.Typeface.BOLD);setPadding(0,0,0,dp(10))}
        fun body(value:String,size:Float=14f,color:Int=muted)=TextView(this).apply{text=value;textSize=size;setTextColor(color);setPadding(0,dp(3),0,dp(3))}
        fun roundedButton(value:String,color:Int,action:()->Unit)=Button(this).apply{
            text=value;textSize=14f;isAllCaps=false;setTextColor(if(color==accent)Color.rgb(5,24,31) else Color.WHITE)
            setTypeface(null,android.graphics.Typeface.BOLD);background=android.graphics.drawable.GradientDrawable().apply{setColor(color);cornerRadius=dp(14).toFloat()}
            setPadding(dp(12),dp(5),dp(12),dp(5));setOnClickListener{action()}
        }
        val brand=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        val mark=TextView(this).apply{text="↓";textSize=28f;gravity=Gravity.CENTER;setTextColor(Color.rgb(5,24,31));background=android.graphics.drawable.GradientDrawable().apply{setColor(accent);cornerRadius=dp(16).toFloat()};setPadding(dp(13),dp(5),dp(13),dp(5))}
        brand.addView(mark,LinearLayout.LayoutParams(-2,-2).apply{rightMargin=dp(13)})
        val brandText=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        brandText.addView(TextView(this).apply{text="Bot-descarga";textSize=25f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD)})
        brandText.addView(body("Gestor de archivos y lotes",13f))
        brand.addView(brandText)
        root.addView(brand,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(22)})
        val site=panel()
        site.addView(heading("CUENTA Y PLATAFORMA"))
        siteButton=roundedButton("▣  "+sites[selected].label+"   ▾",surface2){chooseSite()}
        siteButton.setTextColor(Color.WHITE)
        site.addView(siteButton,LinearLayout.LayoutParams(-1,dp(48)))
        val accountRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        accountButton=roundedButton("⚙ Cuenta",Color.rgb(42,62,82)){accountSettings()}
        accountRow.addView(accountButton,LinearLayout.LayoutParams(0,dp(48),1f).apply{rightMargin=dp(6)})
        accountRow.addView(roundedButton("Iniciar sesión",accent){loginSelected()},LinearLayout.LayoutParams(0,dp(48),1f).apply{leftMargin=dp(6)})
        site.addView(accountRow,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        root.addView(site,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(16)})
        val input=panel()
        input.addView(heading("NUEVO LOTE"))
        input.addView(TextView(this).apply{text="Añade enlaces directos";textSize=19f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD)})
        input.addView(body("Un enlace por línea. Los enlaces completados se retiran automáticamente del campo.",13f))
        links=EditText(this).apply{
            hint="https://sitio…/archivo.pdf\nhttps://sitio…/video.mp4"
            setTextColor(Color.WHITE);setHintTextColor(Color.rgb(105,129,150));gravity=Gravity.TOP
            minLines=5;maxLines=8;textSize=14f
            setPadding(dp(14),dp(14),dp(14),dp(14))
            background=android.graphics.drawable.GradientDrawable().apply{setColor(Color.rgb(9,19,31));cornerRadius=dp(16).toFloat();setStroke(dp(1),Color.rgb(43,65,85))}
        }
        input.addView(links,LinearLayout.LayoutParams(-1,dp(148)).apply{topMargin=dp(12)})
        input.addView(roundedButton("↓   DESCARGAR LOTE",accent){startBatch()},LinearLayout.LayoutParams(-1,dp(54)).apply{topMargin=dp(14)})
        val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        actions.addView(roundedButton("Ⅱ  Pausar",Color.rgb(45,62,81)){manualPaused.set(true);paused.set(true);setStatus("Pausa manual activada. Pulsa Reanudar.")},LinearLayout.LayoutParams(0,dp(46),1f).apply{rightMargin=dp(5)})
        actions.addView(roundedButton("▶  Reanudar",Color.rgb(45,62,81)){manualPaused.set(false);paused.set(false);setStatus("Reanudación solicitada.")},LinearLayout.LayoutParams(0,dp(46),1f).apply{leftMargin=dp(5)})
        input.addView(actions,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(9)})
        input.addView(roundedButton("Cancelar lote",Color.rgb(125,43,57)){cancelled.set(true);paused.set(false);setStatus("Cancelación solicitada…")},LinearLayout.LayoutParams(-1,dp(44)).apply{topMargin=dp(8)})
        root.addView(input,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(16)})
        val monitor=panel()
        val monitorHead=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        monitorHead.addView(TextView(this).apply{text="Actividad";textSize=19f;setTextColor(Color.WHITE);setTypeface(null,android.graphics.Typeface.BOLD)})
        monitorHead.addView(LinearLayout(this),LinearLayout.LayoutParams(0,1,1f))
        monitorHead.addView(TextView(this).apply{text="● EN VIVO";textSize=11f;setTextColor(accent);setTypeface(null,android.graphics.Typeface.BOLD)})
        monitor.addView(monitorHead)
        monitorText=body("Sin descargas activas. El progreso y la velocidad aparecerán aquí.",14f,Color.rgb(216,229,239))
        monitorText.setPadding(0,dp(12),0,dp(8))
        monitor.addView(monitorText)
        monitorProgress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;progress=0;progressTintList=android.content.res.ColorStateList.valueOf(accent)}
        monitor.addView(monitorProgress,LinearLayout.LayoutParams(-1,dp(8)).apply{topMargin=dp(4)})
        monitor.addView(roundedButton("▤  HISTORIAL DE DESCARGAS",surface2){showDownloadHistory()},LinearLayout.LayoutParams(-1,dp(48)).apply{topMargin=dp(12)})
        monitor.addView(body("Destino: Descargas / Bot descarga",12f).apply{setPadding(0,dp(12),0,0)})
        root.addView(monitor,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(16)})
        val statusPanel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(13),dp(16),dp(13));background=android.graphics.drawable.GradientDrawable().apply{setColor(Color.rgb(12,23,35));cornerRadius=dp(16).toFloat()}}
        status=TextView(this).apply{text="●  Listo para descargar";textSize=13f;setTextColor(Color.rgb(240,194,94))}
        statusPanel.addView(status)
        statusPanel.addView(body("Descargas verificadas antes de retirar cada enlace.",12f))
        root.addView(statusPanel)
        setContentView(scroll)
    }
    private fun chooseSite() {
        AlertDialog.Builder(this).setTitle("Elige plataforma").setItems(sites.map{it.label}.toTypedArray()){_,which->
            selected=which;siteButton.text="Plataforma: "+sites[selected].label+"  ▾";accountButton.text="⚙ Configuración de cuenta";setStatus("Seleccionada "+sites[selected].label+".")
        }.show()
    }
    private fun accountSettings() {
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),dp(8))}
        val username=EditText(this).apply{hint="Usuario";setSingleLine(true);setText(readSecret("u"+selected))}
        val password=EditText(this).apply{hint="Contraseña";inputType=129;setText(readSecret("p"+selected))}
        box.addView(username);box.addView(password)
        AlertDialog.Builder(this).setTitle("Configuración de cuenta · "+sites[selected].label).setView(box)
            .setPositiveButton("Guardar cifrado"){_,_->saveSecret("u"+selected,username.text.toString());saveSecret("p"+selected,password.text.toString());setStatus("Credenciales guardadas cifradas en este dispositivo.")}
            .setNegativeButton("Cancelar",null).show()
    }
    private fun getKey():SecretKey {
        val ks=java.security.KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        if(!ks.containsAlias(alias)){
            val kg=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
            kg.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            kg.generateKey()
        }
        return ks.getKey(alias,null) as SecretKey
    }
    private fun saveSecret(key:String,value:String){
        if(value.isEmpty()){prefs.edit().remove(key).apply();return}
        val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,getKey())
        val payload=c.iv+c.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(key,Base64.encodeToString(payload,Base64.NO_WRAP)).apply()
    }
    private fun readSecret(key:String):String=try{
        val raw=prefs.getString(key,null).orEmpty()
        if(raw.isEmpty()) "" else {
            val bytes=Base64.decode(raw,Base64.NO_WRAP);val c=Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE,getKey(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
            String(c.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8)
        }
    }catch(_:Exception){""}
    private fun loginSelected(){
        val u=readSecret("u"+selected);val p=readSecret("p"+selected)
        if(u.isBlank()||p.isBlank()){accountSettings();return}
        val idx=selected
        setStatus("Conectando a "+sites[idx].label+"…")
        thread {
            try {
                if(idx==0) loginInstec(u,p) else loginEvaPosgrado(u,p)
                runOnUiThread{setStatus("Sesión validada en "+sites[idx].label+". Cookie MoodleSession recibida.")}
            }catch(e:Exception){runOnUiThread{setStatus("Login no verificado: "+(e.message?:e.javaClass.simpleName))}}
        }
    }
    // El bot Python usa login_moodle(base_url) común; se mantienen entradas separadas por institución.
    private fun loginInstec(user:String,password:String)=moodleLoginFlow(0,user,password)
    private fun loginEvaPosgrado(user:String,password:String)=moodleLoginFlow(1,user,password)
    // Solucionador Anubis portado del bot Python. Se invoca exclusivamente para EVA UMCC.
    private fun evaRequestWithAnubis(request:Request):Response {
        val first=client.newCall(request.newBuilder()
            .header("User-Agent","Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
            .header("Accept-Language","es-ES,es;q=0.9,en;q=0.8").build()).execute()
        val html=first.body?.string().orEmpty()
        if(!html.contains("anubis_challenge")) {
            return first.newBuilder().body(html.toResponseBody(first.header("Content-Type")?.toMediaTypeOrNull())).build()
        }
        val pageUrl=first.request.url
        first.close()
        val raw=Regex("""<script[^>]*id=["']anubis_challenge["'][^>]*>([\s\S]*?)</script>""",RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim() ?: throw IOException("Anubis detectado pero no se pudo leer su challenge")
        val root=JSONObject(raw)
        val rules=root.optJSONObject("rules") ?: JSONObject()
        val chObj=root.optJSONObject("challenge")
        val challenge=if(chObj!=null) chObj.optString("randomData",chObj.optString("challenge","")) else root.optString("challenge","")
        val method=if(chObj!=null) chObj.optString("method",rules.optString("algorithm","fast")) else rules.optString("algorithm","fast")
        val difficulty=rules.optInt("difficulty",chObj?.optInt("difficulty",4) ?: 4)
        val challengeId=chObj?.optString("id","").orEmpty().ifBlank{root.optString("id","")}
        if(challenge.isBlank() || method !in listOf("fast","slow") || difficulty !in 1..6)
            throw IOException("Challenge Anubis no compatible (method/difficulty)")
        val started=System.nanoTime()
        val prefix="0".repeat(difficulty)
        var nonce=0L
        var answer=""
        while((System.nanoTime()-started)/1_000_000L < 120_000L) {
            val digest=java.security.MessageDigest.getInstance("SHA-256")
                .digest((challenge+nonce.toString()).toByteArray(Charsets.UTF_8))
            val hex=digest.joinToString(""){"%02x".format(it)}
            if(hex.startsWith(prefix)){answer=hex;break}
            nonce++
        }
        if(answer.isBlank()) throw IOException("Anubis: PoW agotó 120 segundos")
        val elapsed=((System.nanoTime()-started)/1_000_000L).coerceAtLeast(1L)
        val basePrefix=Regex("""<script[^>]*id=["']anubis_base_prefix["'][^>]*>([\s\S]*?)</script>""",RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()?.let{try{JSONObject("{\"v\":$it}").optString("v","")}catch(_:Exception){it.trim('"')}}.orEmpty()
        val origin=pageUrl.scheme+"://"+pageUrl.host+(if(pageUrl.port!=(if(pageUrl.scheme=="https")443 else 80)) ":"+pageUrl.port else "")
        val passUrl=(origin+basePrefix+"/.within.website/x/cmd/anubis/api/pass-challenge").toHttpUrl().newBuilder()
            .addQueryParameter("response",answer).addQueryParameter("nonce",nonce.toString())
            .addQueryParameter("redir",pageUrl.encodedPath+(pageUrl.encodedQuery?.let{"?$it"} ?: ""))
            .addQueryParameter("elapsedTime",maxOf(1000L,elapsed).toString())
            .apply{if(challengeId.isNotBlank())addQueryParameter("id",challengeId)}.build()
        val pass=client.newCall(Request.Builder().url(passUrl).get()
            .header("User-Agent","Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36").build()).execute()
        pass.use { if(it.code !in 200..399) throw IOException("Anubis pass-challenge HTTP "+it.code) }
        if(synchronized(sessions){sessions[1].orEmpty().none{it.name.contains("anubis",true)}})
            throw IOException("Anubis no entregó cookie de validación")
        Thread.sleep((1000L-elapsed).coerceAtLeast(0L))
        val retry=client.newCall(request.newBuilder()
            .header("User-Agent","Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
            .header("Accept-Language","es-ES,es;q=0.9,en;q=0.8").build()).execute()
        val retryHtml=retry.body?.string().orEmpty()
        if(retryHtml.contains("anubis_challenge")) { retry.close(); throw IOException("EVA volvió a presentar Anubis tras resolverlo") }
        return retry.newBuilder().body(retryHtml.toResponseBody(retry.header("Content-Type")?.toMediaTypeOrNull())).build()
    }

    private fun moodleLoginFlow(index:Int,user:String,password:String):List<Cookie>{
        val base=sites[index].base.trimEnd('/')
        val login=base+"/login/index.php"
        val get=if(index==1) evaRequestWithAnubis(Request.Builder().url(login).get().build()) else client.newCall(Request.Builder().url(login).get().build()).execute()
        val html=get.use{if(!it.isSuccessful)throw IOException("HTTP "+it.code+" al abrir login");it.body?.string().orEmpty()}
        val token=Regex("""name=["']logintoken["'][^>]*value=["']([^"']+)["']""").find(html)?.groupValues?.get(1)
            ?:Regex("""value=["']([^"']+)["'][^>]*name=["']logintoken["']""").find(html)?.groupValues?.get(1)
            ?:throw IOException("No aparece logintoken: formulario Moodle distinto o página de mantenimiento")
        val form=FormBody.Builder().add("username",user).add("password",password).add("logintoken",token).add("anchor","").build()
        val post=if(index==1) evaRequestWithAnubis(Request.Builder().url(login).post(form).build()) else client.newCall(Request.Builder().url(login).post(form).build()).execute()
        val finalUrl=post.use{it.request.url.toString()}
        if(finalUrl.contains("/login/index.php"))throw IOException("Moodle rechazó usuario/contraseña o requiere otro paso")
        val cookies=synchronized(sessions){sessions[index].orEmpty().toList()}
        if(cookies.none{it.name.startsWith("MoodleSession")})throw IOException("Respuesta sin cookie MoodleSession; sesión no confirmada")
        // Como en el bot, intenta token moodle_mobile_app sin exigirlo para la sesión web.
        try{
            val tokenReq=Request.Builder().url(base+"/login/token.php").post(FormBody.Builder().add("username",user).add("password",password).add("service","moodle_mobile_app").build()).build()
            client.newCall(tokenReq).execute().use{resp->resp.body?.string()?.let{body->if(body.startsWith("{"))JSONObject(body).optString("token","")}}
        }catch(_:Exception){}
        return cookies
    }
    private fun removeSuccessfulLink(successfulUrl:String){
        runOnUiThread {
            val target=successfulUrl.trim()
            val lines=links.text.toString().lines()
            var removed=false
            val kept=lines.filter { line ->
                if(!removed && line.trim().trimEnd(',', ';')==target){removed=true;false}else true
            }
            if(removed) links.setText(kept.joinToString("\n").trim())
        }
    }
    private fun verifyDownloadedFile(source:File):Long{
        if(!source.exists()||!source.isFile)throw IOException("No existe el archivo descargado")
        val bytes=source.length()
        if(bytes<=0L)throw IOException("Descarga vacía (0 bytes)")
        val expected=monitorExpected
        if(expected>0L&&bytes!=expected)throw IOException("Archivo incompleto: "+bytes+" de "+expected+" bytes")
        // Rechaza páginas de error/login guardadas con extensión de archivo.
        source.inputStream().use { input ->
            val head=ByteArray(512);val n=input.read(head)
            val text=if(n>0)String(head,0,n,Charsets.UTF_8).trimStart().lowercase() else ""
            if(text.startsWith("<!doctype html")||text.startsWith("<html")||text.contains("<html")&&text.contains("login"))throw IOException("El servidor devolvió HTML/login, no el archivo")
        }
        return bytes
    }
    private fun verifyPublished(name:String,expectedBytes:Long):Boolean{
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q){
            val projection=arrayOf(MediaStore.Downloads.SIZE)
            val selection=MediaStore.Downloads.DISPLAY_NAME+"=? AND "+MediaStore.Downloads.RELATIVE_PATH+"=?"
            contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,projection,selection,arrayOf(name,Environment.DIRECTORY_DOWNLOADS+"/Bot descarga/"),null)?.use{cur->
                while(cur.moveToNext())if(cur.getLong(0)==expectedBytes)return true
            }
            return false
        }
        val f=File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"Bot descarga/$name")
        return f.isFile&&f.length()==expectedBytes
    }
    private fun startBatch(){
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"),7402);setStatus("Permite notificaciones y vuelve a pulsar Descargar lote.");return}
        if(!running.compareAndSet(false,true)){setStatus("Ya hay un lote en ejecución.");return}
        val urls=links.text.toString().split(Regex("\\s+")).map{it.trim().trimEnd(',', ';')}.filter{it.startsWith("https://")}.distinct()
        if(urls.isEmpty()){running.set(false);setStatus("Pega al menos un enlace HTTPS.");return}
        val base=sites[selected].base
        val host=URL(base).host
        if(urls.any{try{URL(it).host!=host}catch(_:Exception){true}}){running.set(false);setStatus("Solo se admiten enlaces del dominio "+host+" de la plataforma elegida.");return}
        if(synchronized(sessions){sessions[selected].orEmpty().none{it.name.startsWith("MoodleSession")}}){
            running.set(false);setStatus("Inicia sesión primero en la plataforma seleccionada.");return
        }
        val idx=selected
        cancelled.set(false);paused.set(false);manualPaused.set(false)
        val fg=android.content.Intent(this, DownloadForegroundService::class.java).setAction(DownloadForegroundService.ACTION_START)
        if(Build.VERSION.SDK_INT>=26) startForegroundService(fg) else startService(fg)
        thread {
            var done=0
            monitorDone=0;monitorTotal=urls.size;monitorFile="Preparando lote";monitorBytes=0;monitorExpected=0;monitorSpeed=0;refreshMonitor()
            val folder=File(cacheDir,"BotDescarga-parciales").apply{mkdirs()}
            val batchId=java.util.UUID.randomUUID().toString()
            for((i,url) in urls.withIndex()){
                if(cancelled.get())break
                val itemStarted=System.nanoTime()
                val historyName=filenameFromUrl(url,"parte_"+(i+1))
                try{
                    val name=historyName
                    monitorFile=name;monitorBytes=0;monitorExpected=0;monitorSpeed=0;refreshMonitor()
                    runOnUiThread{setStatus("("+ (i+1)+"/"+urls.size+") Descargando "+name)}
                    val temp=File(folder,name)
                    downloadResumable(url,temp,host,idx)
                    val verifiedBytes=verifyDownloadedFile(temp)
                    publishToDownloads(temp,name)
                    if(!verifyPublished(name,verifiedBytes))throw IOException("No se confirmó tamaño íntegro en Descargas/Bot descarga")
                    // Quitamos la línea del campo de pegado solo tras verificar copia final y tamaño.
                    removeSuccessfulLink(url)
                    temp.delete();File(temp.absolutePath+".part").delete()
                    saveHistory(batchId,idx,url,name,((System.nanoTime()-itemStarted)/1_000_000L),true,"")
                    done++;monitorDone=done;refreshMonitor()
                }catch(e:Exception){
                    saveHistory(batchId,idx,url,historyName,((System.nanoTime()-itemStarted)/1_000_000L),false,e.message?:e.javaClass.simpleName)
                    runOnUiThread{setStatus("Error "+(i+1)+"/"+urls.size+": "+e.message+". Se conserva el enlace para reintentar.")}
                }
            }
            running.set(false)
            monitorFile=if(cancelled.get())"Lote cancelado" else "Lote terminado";refreshMonitor()
            startService(android.content.Intent(this@MainActivity, DownloadForegroundService::class.java).setAction(DownloadForegroundService.ACTION_STOP))
            runOnUiThread{setStatus("Lote finalizado: "+done+"/"+urls.size+". Archivos guardados en Descargas/Bot descarga.")}
        }
    }
    private fun publishToDownloads(source:File,name:String){
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.Q){
            val values=ContentValues().apply{
                put(MediaStore.Downloads.DISPLAY_NAME,name)
                put(MediaStore.Downloads.MIME_TYPE,MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "")) ?: "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Bot descarga")
                put(MediaStore.Downloads.IS_PENDING,1)
            }
            val resolver=contentResolver
            val uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values) ?: throw IOException("No se pudo crear archivo en Descargas")
            try{
                resolver.openOutputStream(uri,"w")?.use{out->source.inputStream().use{it.copyTo(out)}} ?: throw IOException("No se pudo abrir destino de Descargas")
                values.clear();values.put(MediaStore.Downloads.IS_PENDING,0)
                resolver.update(uri,values,null,null)
            }catch(e:Exception){resolver.delete(uri,null,null);throw e}
        }else{
            val dir=File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"Bot descarga").apply{mkdirs()}
            source.copyTo(File(dir,name),overwrite=true)
        }
    }
    private fun filenameFromUrl(url:String,fallback:String):String{
        val path=URL(url).path.substringAfterLast('/').ifBlank{fallback}
        return URLDecoder.decode(path,"UTF-8").replace(Regex("""[\\/:*?"<>|]"""),"_").take(180)
    }
    private fun deviceRxSpeed():Long{
        val now=TrafficStats.getTotalRxBytes()
        if(now==TrafficStats.UNSUPPORTED.toLong())return -1
        val nowTime=System.nanoTime();val oldBytes=lastRx;val oldTime=lastRxTime
        lastRx=now;lastRxTime=nowTime
        if(oldBytes<0||nowTime<=oldTime)return 0
        return ((now-oldBytes)*1_000_000_000L/(nowTime-oldTime).coerceAtLeast(1)).coerceAtLeast(0)
    }
    private fun downstreamEstimateKbps():Int {
        return try {
            val cm=getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps=cm.getNetworkCapabilities(cm.activeNetwork)
            caps?.linkDownstreamBandwidthKbps ?: 0
        } catch(_:Exception){0}
    }
    // Hysteresis: baja de 80 KB/s pausa; libera al superar 100 KB/s RX o estimación >=800 kbps.
    private fun adaptiveGate(){
        while(!cancelled.get()){
            if(paused.get()){
                if(manualPaused.get()){Thread.sleep(900);continue}
                Thread.sleep(900)
                val speed=deviceRxSpeed()
                val estimatedKbps=downstreamEstimateKbps()
                if(speed>100*1024||estimatedKbps>=800){paused.set(false);runOnUiThread{setStatus("Red disponible (RX "+(speed/1024)+" KB/s; estimación "+estimatedKbps+" kbps). Reanudando…")};return}
                continue
            }
            val speed=deviceRxSpeed()
            if(speed>=0&&speed<80*1024){
                paused.set(true);runOnUiThread{setStatus("RX "+(speed/1024)+" KB/s <80. Pausado; espera >100 KB/s para reanudar.")}
                continue
            }
            return
        }
    }
    private fun downloadResumable(url:String,file:File,host:String,index:Int){
        val part=File(file.absolutePath+".part");var tries=0
        while(tries<15&&!cancelled.get()){
            while(paused.get()&&!cancelled.get()){if(index==0&&!manualPaused.get())adaptiveGate() else Thread.sleep(250)}
            val offset=if(part.exists())part.length() else 0L
            val conn=(URL(url).openConnection() as HttpURLConnection).apply{
                connectTimeout=30000;readTimeout=7000;instanceFollowRedirects=true
                setRequestProperty("Referer",sites[index].base+"/")
                val cookieHeader=synchronized(sessions){sessions[index].orEmpty().joinToString("; "){c->c.name+"="+c.value}}
                if(cookieHeader.isNotBlank())setRequestProperty("Cookie",cookieHeader)
                if(offset>0)setRequestProperty("Range","bytes="+offset+"-")
            }
            try{
                conn.connect()
                if(conn.responseCode !in listOf(200,206))throw IOException("HTTP "+conn.responseCode)
                if(offset>0&&conn.responseCode==200)part.delete()
                val append=offset>0&&conn.responseCode==206
                val contentLen=conn.contentLengthLong
                monitorExpected=if(contentLen>0)(if(append)offset+contentLen else contentLen)else 0L
                monitorBytes=if(append)offset else 0L
                var speedBytes=monitorBytes;var speedTime=System.nanoTime();refreshMonitor()
                conn.inputStream.use{input->java.io.FileOutputStream(part,append).use{out->
                    val buf=ByteArray(64*1024)
                    while(!cancelled.get()){
                        // EVA: no pausa por velocidad; procesa sus fragmentos sin detenerlos.
                        // INSTEC: control adaptativo bajo 80 KB/s y reanudación sobre 100 KB/s.
                        if(paused.get()){if(index==0&&!manualPaused.get())adaptiveGate() else Thread.sleep(250);continue}
                        val n=try{input.read(buf)}catch(_:java.net.SocketTimeoutException){if(index==0)adaptiveGate();continue}
                        if(n<0)break
                        out.write(buf,0,n);out.flush();monitorBytes+=n
                        val now=System.nanoTime()
                        if(now-speedTime>=700_000_000L){monitorSpeed=((monitorBytes-speedBytes)*1_000_000_000L/(now-speedTime).coerceAtLeast(1)).coerceAtLeast(0);speedBytes=monitorBytes;speedTime=now;refreshMonitor()}
                        if(index==0)adaptiveGate()
                    }
                }}
                if(cancelled.get())throw IOException("cancelado")
                if(file.exists())file.delete()
                if(!part.renameTo(file))throw IOException("no se pudo finalizar el archivo")
                return
            }catch(e:Exception){tries++;if(cancelled.get())throw IOException("cancelado");Thread.sleep((tries*1200L).coerceAtMost(10000))}
            finally{conn.disconnect()}
        }
        throw IOException("reintentos agotados; parcial guardado")
    }
 
    private fun saveHistory(batch:String,index:Int,url:String,name:String,elapsed:Long,success:Boolean,error:String){
        synchronized(prefs){
            val arr=try{org.json.JSONArray(prefs.getString("download_history","[]"))}catch(_:Exception){org.json.JSONArray()}
            val item=JSONObject().put("batch",batch).put("site",sites[index].label).put("url",url).put("name",name)
                .put("elapsed",elapsed).put("success",success).put("error",error).put("when",System.currentTimeMillis())
            arr.put(item)
            while(arr.length()>500)arr.remove(0)
            prefs.edit().putString("download_history",arr.toString()).apply()
        }
    }
    private fun showDownloadHistory(){
        val arr=try{org.json.JSONArray(prefs.getString("download_history","[]"))}catch(_:Exception){org.json.JSONArray()}
        val content=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(10))}
        val sc=ScrollView(this);sc.addView(content)
        if(arr.length()==0) content.addView(label("Todavía no hay descargas registradas."))
        else{
            val batches=linkedMapOf<String,MutableList<JSONObject>>()
            for(i in arr.length()-1 downTo 0){val o=arr.optJSONObject(i)?:continue;batches.getOrPut(o.optString("batch")){mutableListOf()}.add(o)}
            batches.forEach{(id,items)->
                content.addView(label("LOTE · "+java.text.SimpleDateFormat("dd/MM/yyyy HH:mm",java.util.Locale.getDefault()).format(java.util.Date(items.last().optLong("when"))),17f))
                content.addView(label(items.last().optString("site")+" · "+items.size+" enlace(s)",12f))
                items.forEach{item->
                    val row=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(9),dp(12),dp(9));background=android.graphics.drawable.GradientDrawable().apply{setColor(panel);cornerRadius=dp(12).toFloat()}}
                    val state=if(item.optBoolean("success"))"✓ COMPLETADO" else "✕ FALLÓ"
                    row.addView(label(state+"   ·   "+formatDuration(item.optLong("elapsed")),13f))
                    row.addView(label(item.optString("name"),14f))
                    row.addView(label(item.optString("url"),10f))
                    if(!item.optBoolean("success"))row.addView(label(item.optString("error"),11f))
                    content.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
                }
            }
        }
        AlertDialog.Builder(this).setTitle("Historial de descargas").setView(sc)
            .setPositiveButton("Cerrar",null).setNeutralButton("Borrar historial"){_,_->prefs.edit().remove("download_history").apply();setStatus("Historial borrado.")}.show()
    }
    private fun formatDuration(ms:Long):String{
        val sec=(ms/1000).coerceAtLeast(0);return if(sec<60)"${sec}s" else "${sec/60} min ${sec%60}s"
    }
    private fun refreshMonitor(){
        val expected=monitorExpected
        val pct=if(expected>0)(monitorBytes*100/expected).toInt().coerceIn(0,100)else 0
        val shownName=if(monitorFile.length>52)monitorFile.take(25)+"…"+monitorFile.takeLast(22) else monitorFile
        val details=listOf(
            "ARCHIVO",
            shownName,
            "",
            "LOTE  $monitorDone / $monitorTotal completados",
            "RECIBIDO  "+formatBytes(monitorBytes)+(if(expected>0)" / "+formatBytes(expected)+"  ·  "+pct+"%" else "  ·  tamaño desconocido"),
            "VELOCIDAD  "+formatBytes(monitorSpeed)+"/s"
        ).joinToString("\n")
        runOnUiThread{if(::monitorText.isInitialized){monitorText.text=details;if(::monitorProgress.isInitialized)monitorProgress.progress=pct}}
        if(running.get()) DownloadForegroundService.update(this,monitorFile,monitorBytes,monitorExpected,monitorSpeed,monitorDone,monitorTotal,paused.get())
    }
    private fun formatBytes(bytes:Long):String{if(bytes<1024)return "$bytes B";val units=arrayOf("KB","MB","GB","TB");var value=bytes.toDouble()/1024;var i=0;while(value>=1024&&i<units.lastIndex){value/=1024;i++};return String.format(java.util.Locale.US,"%.1f %s",value,units[i])}
    private fun setStatus(text:String){status.text=text}
    override fun onDestroy(){super.onDestroy()}
    companion object {
        @JvmField val paused = AtomicBoolean(false)
        @JvmField val manualPaused = AtomicBoolean(false)
        @JvmField val cancelled = AtomicBoolean(false)
        @JvmField val running = AtomicBoolean(false)
    }
}