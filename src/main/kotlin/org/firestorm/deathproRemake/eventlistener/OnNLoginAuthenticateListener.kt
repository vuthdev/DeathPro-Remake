package org.firestorm.deathproRemake.eventlistener

import com.nickuc.login.api.event.bukkit.auth.AuthenticateEvent
import com.nickuc.login.api.event.bukkit.auth.PremiumLoginEvent
import com.nickuc.login.api.event.bukkit.auth.SessionLoginEvent
import org.bukkit.event.EventHandler
import org.firestorm.deathproRemake.DeathproRemake
import org.firestorm.deathproRemake.base.BaseListener

/**
 * Listens to nLogin authentication completion events.
 *
 * When a player finishes authenticating (via password, session, or premium),
 * DeathPro immediately restores their ghost mode and corpse if they were
 * waiting in the auth pending queue. This is the primary restoration trigger;
 * AuthGate.tick() remains as a safety net.
 */
class OnNLoginAuthenticateListener(private val p: DeathproRemake): BaseListener(p) {

    @EventHandler
    fun onAuthenticate(e: AuthenticateEvent) {
        p.authGate.onAuthenticated(e.player)
    }

    @EventHandler
    fun onSessionLogin(e: SessionLoginEvent) {
        p.authGate.onAuthenticated(e.player)
    }

    @EventHandler
    fun onPremiumLogin(e: PremiumLoginEvent) {
        p.authGate.onAuthenticated(e.player)
    }
}
