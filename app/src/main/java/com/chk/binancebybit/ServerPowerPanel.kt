package com.chk.binancebybit

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.*

@Suppress("DEPRECATION")
internal class ServerPowerPanel(private val owner: Activity,
        private val gateway: PowerGateway = RenderPowerGateway()) : LinearLayout(owner) {
    private val main = Handler(Looper.getMainLooper())
    private var seq = 0
    private var token: String? = null // Owner session only, never persisted/exported.
    private var expires = 0L
    private var renderState = PowerState.ERROR
    private var reading = false
    private var lastRead = 0L
    private var dialog: AlertDialog? = null
    private fun caption(value: String) = TextView(owner).apply { text = value; setTextColor(Color.LTGRAY); textSize=14f }
    private fun toggle(title: String) = Switch(owner).apply { text=title; textSize=17f; setTextColor(Color.WHITE) }
    private val local = toggle("Serveur personnel · liaison CHK Crypto")
    private val localInfo = caption("")
    private val route = toggle("Serveur Render · liaison CHK Crypto")
    private val routeInfo = caption("")
    private val probe = Button(owner).apply { text="Tester la liaison Render (peut la réveiller)"; isAllCaps=false }
    private var probing=false
    private var probeTicket=0
    // Deliberately separate from each local switch; physical controls are off by default.
    private val render = Button(owner).apply { text="Commande d’hébergement"; isAllCaps=false; visibility=View.GONE }
    private val renderInfo = caption("État non vérifié")
    private val refresh = Button(owner).apply { text = "Vérifier l’hébergement dédié"; isAllCaps=false }
    private val periodic = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            refreshLocal()
            if (token != null && SystemClock.elapsedRealtime() >= expires && !reading) forget("Session terminée")
            if (token != null && !reading && isShown && SystemClock.elapsedRealtime() - lastRead >= 30_000L) inspect(null)
            main.postDelayed(this, 5000)
        }
    }
    init {
        orientation = VERTICAL
        val p = (14*resources.displayMetrics.density).toInt()
        setPadding(p,p,p,p); setBackgroundColor(Color.rgb(26,31,37))
        addView(local); addView(localInfo)
        addView(caption("Ce bouton connecte ou déconnecte ce téléphone. Le PC et ses autres applications restent allumés."))
        addView(route); addView(routeInfo); addView(probe)
        addView(caption("Ces interrupteurs concernent CHK Crypto sur ce téléphone. Couper la liaison ne suspend pas l’hébergement, ne garantit pas d’économies et n’annule pas les ordres."))
        addView(refresh); addView(renderInfo); addView(render)
        route.isChecked=RenderRoute.enabled(owner)
        fun routeLabel() {
            routeInfo.text=if (route.isChecked) "Liaison autorisée · disponibilité non vérifiée" else "Liaison coupée · aucun nouvel appel direct à Render"
            probe.isEnabled=route.isChecked && !probing
        }
        routeLabel()
        route.setOnClickListener {
            val wanted=route.isChecked
            try { RenderRoute.set(owner,wanted) } catch (_:Exception) {
                Toast.makeText(owner,"Le réglage Render n’a pas été enregistré.",Toast.LENGTH_LONG).show()
            }
            probeTicket++; probing=false; route.isChecked=RenderRoute.enabled(owner); routeLabel()
        }
        probe.setOnClickListener {
            if (probing || !RenderRoute.enabled(owner)) return@setOnClickListener
            val epoch=++probeTicket; probing=true; probe.isEnabled=false; routeInfo.text="Vérification en cours…"
            Thread({
                val ok=runCatching { RenderRoute.probe(owner) }.isSuccess
                main.post { if(epoch==probeTicket && isAttachedToWindow) {
                    probing=false; probe.isEnabled=RenderRoute.enabled(owner)
                    routeInfo.text=if(ok) "Serveur joignable lors du dernier test" else "Serveur non joignable lors du test · veille ou panne possibles"
                } }
            },"CHK-render-probe").start()
        }
        render.isEnabled = false
        local.setOnClickListener {
            val wanted = local.isChecked
            refreshLocal()
            if (!CryptoUniversalAgent.isPaired(owner) || (wanted && CryptoUniversalAgent.needsRePair(owner))) {
                owner.startActivity(Intent(owner, CryptoUniversalActivity::class.java))
            } else {
                val previous = CryptoUniversalAgent.isEnabled(owner)
                try {
                    CryptoUniversalAgent.enable(owner,wanted)
                    if (wanted) CryptoUniversalService.start(owner) else CryptoUniversalService.stop(owner)
                } catch (_: Exception) {
                    runCatching { CryptoUniversalAgent.enable(owner,previous) }
                    Toast.makeText(owner,"La liaison n’a pas pu être modifiée.",Toast.LENGTH_LONG).show()
                }
                refreshLocal()
            }
        }
        render.setOnClickListener {
            val wanted = renderState.enabled == false
            if (token == null || SystemClock.elapsedRealtime() >= expires) forget("Reconnecte-toi puis vérifie l’état.")
            else if (!reading && renderState.enabled != null && wanted != renderState.enabled) {
                val message = if (wanted) "Reprendre le service Render ? Il pourra de nouveau consommer des heures."
                else "Suspendre le service Render partagé ? Le relais, les analyses et les automatismes qui en dépendent seront indisponibles. Les ordres déjà placés sur les plateformes ne seront pas annulés."
                dialog = AlertDialog.Builder(owner).setTitle("Serveur Render").setMessage(message)
                    .setPositiveButton(if (wanted) "Reprendre" else "Suspendre") { _,_ -> change(wanted) }
                    .setNegativeButton("Annuler",null).show()
            }
        }
        refresh.setOnClickListener {
            if (reading) return@setOnClickListener
            if (token == null || SystemClock.elapsedRealtime() >= expires) {
                forget("Connexion au contrôleur personnel nécessaire")
                val input = EditText(owner).apply {
                    hint="Mot de passe administrateur du PC"
                    inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    isSaveEnabled=false; isSingleLine=true
                }
                dialog=AlertDialog.Builder(owner).setTitle("Autoriser les commandes Render")
                    .setMessage("Ton mot de passe CHK va uniquement à ton serveur personnel. Il n’est pas enregistré.")
                    .setView(input).setNegativeButton("Annuler",null)
                    .setPositiveButton("Vérifier") { _,_ ->
                        val pass=input.text.toString(); input.text.clear()
                        if (pass.isNotEmpty()) inspect(pass)
                    }.create().also { it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE); it.show() }
            } else inspect(null)
        }
        refreshLocal()
    }
    private fun refreshLocal() {
        local.isChecked=CryptoUniversalAgent.isEnabled(owner)
        localInfo.text=CryptoUniversalAgent.status(owner)
    }
    private fun forget(reason: String) {
        token=null; expires=0; renderState=PowerState.ERROR
        render.visibility=View.GONE; render.isEnabled=false; renderInfo.text=reason
        refresh.text="Vérifier l’hébergement dédié"
    }
    private fun begin(label: String): Int {
        reading=true; render.isEnabled=false; refresh.isEnabled=false; renderInfo.text=label
        return ++seq
    }
    private fun publish(ticket: Int, block: () -> Unit) = main.post {
        if (ticket == seq && isAttachedToWindow && !owner.isDestroyed) block()
    }
    private fun finish(result: PowerState, note: String = "") {
        reading=false; lastRead=SystemClock.elapsedRealtime(); refresh.isEnabled=true; renderState=result
        render.visibility=if(result.enabled!=null) View.VISIBLE else View.GONE
        render.isEnabled=result.enabled!=null
        render.text=if(result.enabled==false) "Reprendre l’instance dédiée" else "Suspendre l’instance dédiée"
        renderInfo.text=if(result==PowerState.ERROR) "Commande indisponible : instance dédiée ou état non confirmé." else "Hébergement : "+result.label+note
        refresh.text="Actualiser l’hébergement"
    }
    private fun failed(e: Exception, afterWrite: Boolean=false) {
        finish(PowerState.ERROR)
        val info=if (e is PowerFailure) e.message.orEmpty() else "Connexion au contrôleur impossible"
        if (e is PowerFailure && (e.status==401 || e.status==403)) forget(info)
        renderInfo.text=if (afterWrite) "Résultat non confirmé. $info. Actualise avant de réessayer." else info
    }
    private fun inspect(password: String?) {
        val ticket=begin("Lecture de l’état…"); val previous=token
        Thread({
            try {
                val t=if(password!=null) gateway.login(password) else requireNotNull(previous)
                val result=gateway.status(t)
                publish(ticket) { token=t; if(password!=null) expires=SystemClock.elapsedRealtime()+5*60_000L; finish(result) }
            } catch (e: Exception) { publish(ticket) { failed(e) } }
        },"CHK-power-read").start()
    }
    private fun change(wanted: Boolean) {
        val t=token ?: return
        if (SystemClock.elapsedRealtime() >= expires) { forget("Session terminée"); return }
        val ticket=begin("Transmission de la commande…")
        Thread({
            try {
                var result=gateway.status(t)
                if (result.enabled == null) { publish(ticket) { finish(result) }; return@Thread }
                if (result.enabled != wanted) {
                    gateway.set(t,wanted) // exactly once; GETs below do not change the service.
                    result=gateway.status(t)
                }
                var n=0
                while (result.enabled!=wanted && result!=PowerState.ERROR && n++<3) {
                    Thread.sleep(1000); result=gateway.status(t)
                }
                publish(ticket) {
                    if(result.enabled==wanted) finish(result)
                    else { finish(PowerState.ERROR); renderInfo.text="Commande transmise, changement non confirmé. Actualise l’état." }
                }
            } catch (e: Exception) { publish(ticket) { failed(e,true) } }
        },"CHK-power-command").start()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); main.post(periodic) }
    override fun onDetachedFromWindow() {
        seq++; probeTicket++; probing=false; reading=false; refresh.isEnabled=true; main.removeCallbacks(periodic)
        dialog?.dismiss(); dialog=null; forget("État non vérifié")
        super.onDetachedFromWindow()
    }
}
