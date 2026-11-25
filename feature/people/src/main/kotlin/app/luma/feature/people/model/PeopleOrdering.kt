package app.luma.feature.people.model

/**
 * Keeps "You" first and the unnamed-people order stable for one visit to People.
 *
 * The catalog orders named people by name and unnamed groups by photo count, and clustering keeps
 * changing those counts. Re-sorting on every tick can move a cover between pointer-down and
 * pointer-up, so a tap aimed at one group visually opens the group that moved into that place.
 * "You" is hoisted explicitly: marking a new person as yourself must move them to the top now,
 * not wait for a name-order or count change. Named people stay in their current name order; an
 * unnamed group keeps the position it was first seen at, and a newly formed group is appended.
 * Counts still update in place on each card.
 */
fun stablePeopleOrder(previous: List<Long>, people: List<PersonCard>): List<PersonCard> {
    if (people.isEmpty()) return emptyList()
    val me = people.filter { it.isMe }
    val rest = if (me.isEmpty()) people else people.filterNot { it.isMe }
    val named = rest.filter { it.named }
    if (previous.isEmpty()) return me + named + rest.filter { !it.named }
    val byId = people.associateBy { it.key }
    val knownUnnamed = previous.mapNotNull { byId[it] }.filter { !it.named && !it.isMe }
    val known = knownUnnamed.mapTo(HashSet(knownUnnamed.size * 2)) { it.key }
    val newUnnamed = rest.filter { !it.named && it.key !in known }
    return me + named + knownUnnamed + newUnnamed
}
