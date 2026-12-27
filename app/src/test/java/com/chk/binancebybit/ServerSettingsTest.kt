package com.chk.binancebybit

import android.app.Activity
import android.app.AlertDialog
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
class ServerSettingsTest {
    @Test fun exactReleaseAssetOnly() {
        val url=ServerDirectory.stableApk("0.11.9")
        assertTrue(ServerDirectory.accepts("0.11.9",url))
        for (u in listOf(url+"?other",url.replace("stable","debug"),url.replace("github.com","github.com.invalid"),
            url.replace("0.11.9","0.11.8"),url.replace("https:","http:")))
            assertFalse(ServerDirectory.accepts("0.11.9",u))
        assertFalse(ServerDirectory.accepts("../latest",""))
    }
    @Test fun missingOrConflictingStateNeverEnablesSwitch() {
        for (value in listOf("""{}""","""{"state":"off","enabled":true}""",
            """{"state":"other","enabled":false}"""))
            assertNull(PowerState.parse(JSONObject(value)).enabled)
        assertEquals(PowerState.IDLE,PowerState.parse(JSONObject("""{"state":"idle","enabled":true,"dedicated":true}""")))
        assertNull(PowerState.STOPPING.enabled)
        assertNull(PowerState.parse(JSONObject("""{"state":"on","enabled":true,"dedicated":false}""")).enabled)
    }
    private class Fake : PowerGateway {
        var state=PowerState.ON
        var unavailable=false
        var writes=0
        override fun login(password:String)="fake-owner"
        override fun status(token:String): PowerState { if(unavailable)throw PowerFailure(404); return state }
        override fun set(token:String,enabled:Boolean) { writes++; state=if(enabled)PowerState.ON else PowerState.OFF }
    }
    private fun open(fake: Fake): Pair<Activity,ServerPowerPanel> {
        val act=Robolectric.buildActivity(Activity::class.java).setup().get()
        val panel=ServerPowerPanel(act,fake)
        act.setContentView(panel)
        return act to panel
    }
    private fun eventually(ok:()->Boolean) {
        repeat(200) { shadowOf(Looper.getMainLooper()).idle(); if(ok())return; Thread.sleep(5) }
        fail("UI did not reach expected state")
    }
    private fun login(panel: ServerPowerPanel) {
        (panel.getChildAt(7) as Button).performClick()
        val dialog=ShadowAlertDialog.getLatestAlertDialog()
        fun field(v:android.view.View):EditText? {
            if(v is EditText)return v
            if(v is android.view.ViewGroup) for(i in 0 until v.childCount)field(v.getChildAt(i))?.let{return it}
            return null
        }
        field(dialog.window!!.decorView)!!.setText("test-owner-not-a-real-credential")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
    }
    @Test fun settingsSwitchRequiresOwnerConfirmationThenVerifiedRead() {
        val fake=Fake(); val (_,p)=open(fake)
        val render=p.getChildAt(9) as Button
        assertFalse(render.isEnabled); login(p)
        eventually { render.text.contains("Suspendre") && render.isEnabled }
        assertEquals(0,fake.writes)
        render.performClick()
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertTrue(render.text.contains("Suspendre")); assertEquals(0,fake.writes)
        render.performClick()
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        eventually { render.isEnabled && render.text.contains("Reprendre") }
        assertEquals(1,fake.writes); assertEquals(PowerState.OFF,fake.state)
        assertFalse(CryptoUniversalAgent.isEnabled(p.context))
    }
    @Test fun localRenderOffPersistsAndBlocksBeforeNetworkWithoutAffectingPersonal() {
        val fake=Fake(); val (act,p)=open(fake)
        val local=p.getChildAt(0) as Switch
        val route=p.getChildAt(3) as Switch
        assertTrue(route.isChecked); val personal=local.isChecked
        route.performClick()
        assertFalse(route.isChecked);assertEquals(personal,local.isChecked)
        var called=false
        assertTrue(runCatching{RenderRoute.use(act){called=true}}.isFailure)
        assertFalse(called); assertEquals(0,fake.writes)
        val reopened=ServerPowerPanel(act,fake);act.setContentView(reopened)
        val saved=reopened.getChildAt(3) as Switch
        assertFalse(saved.isChecked); saved.performClick()
        assertTrue(saved.isChecked);RenderRoute.use(act){called=true}
        assertTrue(called);assertEquals(personal,CryptoUniversalAgent.isEnabled(act))
    }
    @Test fun previouslyAcceptedOperationFinishesButNewCallsAreBlocked() {
        val (act,_)=open(Fake())
        RenderRoute.use(act) {
            RenderRoute.set(act,false)
            assertEquals("ok",RenderRoute.use(act){"ok"})
        }
        assertTrue(runCatching {RenderRoute.use(act){error("should not run")} }.exceptionOrNull()?.message?.contains("désactivée")==true)
    }
    @Test fun missingControllerIsNotReportedAsSuspended() {
        val fake=Fake().apply {unavailable=true}; val (_,p)=open(fake); login(p)
        eventually { (p.getChildAt(8) as TextView).text.contains("non installée") }
        assertFalse(p.getChildAt(9).isEnabled); assertEquals(0,fake.writes)
    }
}
