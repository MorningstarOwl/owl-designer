package house.owl.nyx.brain;

/** "Switch to your gothic look": which of her sets of pictures she wears. The words are the bedroom Nyx's too (Looks). */
final class LookWords {
    private LookWords() {
    }

    static Move parse(String heard) {
        String which = Looks.asked(heard);
        return which == null ? null : which.equals(Looks.OTHER) ? new Move("look") : new Move("look").arg("which", which);
    }
}
