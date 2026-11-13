package app.luma.feature.people.model

/**
 * Keeps the unnamed-people order stable for one visit to People.
 *
 * The catalog orders unnamed groups by photo count, and clustering keeps changing those counts.
 * Re-sorting on every tick can move a cover between pointer-down and pointer-up, so a tap aimed at
 * one group visually opens the group that moved into that place. Named people still come first (and
 * follow their current name order, which only changes when the user renames someone); an unnamed
 * group keeps the position it was first seen at, and a newly formed group is appended. Counts still
 * update in place on each card.
 */
fun stablePeopleOrder(previous: List<Long>, people: List<PersonCard>): List<PersonCard> {
    if (people.isEmpty()) return emptyList()
    if (previous.isEmpty()) return people
    val byId = people.associateBy { it.key }
    val named = people.filter { it.named }
    val knownUnnamed = previous.mapNotNull { byId[it] }.filter { !it.named }
    val known = knownUnnamed.mapTo(HashSet(knownUnnamed.size * 2)) { it.key }
    val newUnnamed = people.filter { !it.named && it.key !in known }
    return named + knownUnnamed + newUnnamed
}
