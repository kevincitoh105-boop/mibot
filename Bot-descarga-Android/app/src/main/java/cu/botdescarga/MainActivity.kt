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
    private val paused = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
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
    private fun render() {
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(16),dp(16),dp(12));setBackgroundColor(Color.rgb(18,20,24))}
        root.addView(label("⬇ Bot descarga",26f))
        siteButton=makeButton("Plataforma: "+sites[selected].label+"  ▾"){chooseSite()}
        root.addView(siteButton)
        accountButton=makeButton("⚙ Configuración de cuenta"){accountSettings()}
        root.addView(accountButton)
        root.addView(makeButton("Iniciar sesión en "+sites[selected].label){loginSelected()})
        root.addView(label("Pega un lote de enlaces HTTPS, uno por línea:"))
        links=EditText(this).apply{hint="https://…\nhttps://…";setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY);gravity=Gravity.TOP;minLines=5;setPadding(dp(10),dp(10),dp(10),dp(10));setBackgroundColor(Color.rgb(38,41,46))}
        root.addView(links,LinearLayout.LayoutParams(-1,0,1f))
        val row=LinearLayout(this)
        row.addView(makeButton("Descargar lote"){startBatch()},LinearLayout.LayoutParams(0,dp(52),1f))
        row.addView(makeButton("Pausa manual"){paused.set(true);setStatus("Pausa manual activada. Pulsa Reanudar.")},LinearLayout.LayoutParams(0,dp(52),1f))
        row.addView(makeButton("Reanudar"){paused.set(false);setStatus("Reanudación solicitada.")},LinearLayout.LayoutParams(0,dp(52),1f))
        root.addView(row)
        root.addView(makeButton("Cancelar lote"){cancelled.set(true);paused.set(false);setStatus("Cancelación solicitada…")})
        val monitorCard=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8));setBackgroundColor(Color.rgb(24,43,56))}
        monitorCard.addView(label("📊 VIGILANCIA DE DESCARGAS",18f))
        monitorText=label("Sin descargas activas. Aquí verás archivo, progreso, velocidad y cola.",13f)
        monitorCard.addView(monitorText)
        monitorProgress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;progress=0}
        monitorCard.addView(monitorProgress,LinearLayout.LayoutParams(-1,dp(12)))
        root.addView(monitorCard)
        status=label("Listo. Descarga secuencial con control adaptativo de velocidad.")
        root.addView(status)
        root.addView(label("Los archivos se guardan en la carpeta privada Downloads de la app.",12f))
        setContentView(root)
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
    private fun startBatch(){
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
        cancelled.set(false);paused.set(false)
        thread {
            var done=0
            monitorDone=0;monitorTotal=urls.size;monitorFile="Preparando lote";monitorBytes=0;monitorExpected=0;monitorSpeed=0;refreshMonitor()
            val folder=File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),"Bot descarga").apply{mkdirs()}
            for((i,url) in urls.withIndex()){
                if(cancelled.get())break
                try{
                    // Conservar exactamente el nombre que entrega el enlace; EVA ya incluye ordinales.
                    val name=filenameFromUrl(url,"parte_"+(i+1))
                    monitorFile=name;monitorBytes=0;monitorExpected=0;monitorSpeed=0;refreshMonitor()
                    runOnUiThread{setStatus("("+ (i+1)+"/"+urls.size+") Descargando "+name)}
                    downloadResumable(url,File(folder,name),host,idx);done++;monitorDone=done;refreshMonitor()
                }catch(e:Exception){runOnUiThread{setStatus("Error "+(i+1)+"/"+urls.size+": "+e.message+". Se conserva parcial si existe.")}}
            }
            running.set(false)
            monitorFile=if(cancelled.get())"Lote cancelado" else "Lote terminado";refreshMonitor()
            runOnUiThread{setStatus("Lote finalizado: "+done+"/"+urls.size+". Ruta: "+folder.absolutePath)}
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
            while(index==0&&paused.get()&&!cancelled.get()){adaptiveGate();Thread.sleep(250)}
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
                        if(index==0&&paused.get()){adaptiveGate();continue}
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
    private fun refreshMonitor(){
        val expected=monitorExpected
        val pct=if(expected>0)(monitorBytes*100/expected).toInt().coerceIn(0,100)else 0
        val details="Archivo: "+monitorFile+"\\nLote: "+monitorDone+"/"+monitorTotal+" completados\\nRecibido: "+formatBytes(monitorBytes)+(if(expected>0)" / "+formatBytes(expected)+" ("+pct+"%)"else" (tamaño desconocido)")+"\\nVelocidad: "+formatBytes(monitorSpeed)+"/s"
        runOnUiThread{if(::monitorText.isInitialized){monitorText.text=details;if(::monitorProgress.isInitialized)monitorProgress.progress=pct}}
    }
    private fun formatBytes(bytes:Long):String{if(bytes<1024)return "$bytes B";val units=arrayOf("KB","MB","GB","TB");var value=bytes.toDouble()/1024;var i=0;while(value>=1024&&i<units.lastIndex){value/=1024;i++};return String.format(java.util.Locale.US,"%.1f %s",value,units[i])}
    private fun setStatus(text:String){status.text=text}
    override fun onDestroy(){super.onDestroy()}
}