package app.layby

import android.content.Context

/**
 * A calm sentence for the road: a new one each time the car screen starts (never the same twice in a row,
 * and the whole list goes round before one comes back).
 */
object Zen {
    private val PHRASES = listOf(
        "Respire. La route attendra trois secondes.",
        "Tu n'as pas à tout régler aujourd'hui. Juste le prochain kilomètre.",
        "Ce trajet est à toi : un moment pour penser, ou pour ne penser à rien.",
        "La patience au volant, c'est du temps gagné pour la tête.",
        "Chaque feu rouge est une pause offerte.",
        "Ralentir n'est pas reculer.",
        "Ce qui compte n'est pas d'arriver vite, c'est d'arriver bien.",
        "Laisse passer ceux qui sont pressés : leur journée n'est pas la tienne.",
        "Une épaule détendue conduit mieux qu'une épaule crispée.",
        "Le calme se choisit, un souffle à la fois.",
        "Tu fais de ton mieux. C'est suffisant.",
        "Le chemin compte autant que la destination.",
        "Prends la route comme elle vient, virage après virage.",
        "Ce que tu ne contrôles pas peut rester sur le bas-côté.",
        "Inspire sur quatre temps, expire sur six. Recommence.",
        "La gratitude transforme un trajet ordinaire en moment choisi.",
        "Pense à une chose qui s'est bien passée hier.",
        "Un sourire dans le rétro, et la journée change de couleur.",
        "Les petits pas répétés font les grands voyages.",
        "Aujourd'hui, sois doux avec toi-même.",
        "Tu n'es pas en retard sur ta vie.",
        "Le silence aussi est une musique.",
        "Ton énergie va là où va ton attention.",
        "Un esprit clair voit loin.",
        "Accueille la journée sans la juger d'avance.",
        "Il n'y a pas d'embouteillage dans la tête quand on respire.",
        "Ce moment est le seul qui compte vraiment.",
        "Laisse le stress au parking.",
        "Chaque départ est une page blanche.",
        "Tu as déjà traversé des journées plus difficiles que celle-ci.",
        "La bienveillance commence au clignotant.",
        "Relâche la mâchoire, baisse les épaules, souris.",
        "On ne force pas une fleur à pousser plus vite.",
        "Avance à ton rythme : c'est le bon.",
        "Le meilleur moment pour commencer, c'est maintenant.",
        "Une pensée positive en appelle une autre.",
        "Sois présent : les mains sur le volant, l'esprit sur la route.",
        "Ce qui est fait n'est plus à faire. Ce qui reste peut attendre.",
        "Tu mérites la paix que tu offres aux autres.",
        "Les nuages passent, le ciel reste.",
        "Écoute ta respiration : elle connaît le chemin du calme.",
        "La lune ne se presse jamais, et pourtant elle fait le tour de la Terre.",
        "Un trajet tranquille vaut mieux qu'une minute gagnée.",
        "Fais de ce trajet un sas entre deux moments de ta vie.",
        "Choisis une intention pour aujourd'hui, une seule.",
        "Ton corps te porte depuis le matin : remercie-le.",
        "La sérénité ne s'achète pas, elle s'entraîne.",
        "Pardonner, c'est alléger le coffre.",
        "Regarde la lumière du jour : elle ne sera plus jamais exactement la même.",
        "Tu n'as rien à prouver sur la route.",
        "Le calme est contagieux. Commence par toi.",
        "Il y a toujours un détail beau à remarquer, même sur un trajet connu.",
        "Avancer lentement, c'est encore avancer.",
        "Une respiration profonde, et tout redevient possible.",
        "Ce soir, tu seras fier d'être resté calme.",
        "Les gens que tu aimes t'attendent : prends soin de toi en chemin.",
        "Ta tranquillité est plus précieuse que la place devant.",
        "Laisse la journée d'hier dans le rétroviseur.",
        "La confiance se construit un kilomètre après l'autre.",
        "Ce n'est qu'un trajet, et c'est déjà beaucoup.",
        "Écoute, observe, respire : tu es exactement là où tu dois être.",
        "Ce qui te pèse peut attendre la fin du trajet.",
        "Chaque jour est une nouvelle chance de bien faire.",
        "Sois le conducteur calme que tu aimerais croiser.",
        "La douceur est une force tranquille.",
        "Tu es le pilote de ta journée.",
        "Rien ne presse plus que ta sécurité.",
        "Un pas de côté, un souffle, et l'horizon s'élargit.",
    )

    @Volatile private var current: String? = null

    /** A new sentence for this time in the car (called once when the car screen starts). */
    fun next(c: Context): String {
        val sp = Prefs.sp(c)
        var order = sp.getString("zen_order", null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.filter { it in PHRASES.indices }.orEmpty()
        var pos = sp.getInt("zen_pos", 0)
        if (order.size != PHRASES.size || pos >= order.size) {
            val last = order.getOrNull(pos - 1)
            order = PHRASES.indices.shuffled().let { if (it.first() == last && it.size > 1) it.drop(1) + it.first() else it }
            pos = 0
        }
        val i = order[pos]
        sp.edit().putString("zen_order", order.joinToString(",")).putInt("zen_pos", pos + 1).putInt("zen_last", i).apply()
        return PHRASES[i].also { current = it }
    }

    /** The sentence for this session (picks one the first time). */
    fun now(c: Context): String = current ?: next(c)

    /** The last sentence shown, for the phone's settings. */
    fun preview(c: Context): String = PHRASES.getOrElse(Prefs.sp(c).getInt("zen_last", 0)) { PHRASES[0] }
}
