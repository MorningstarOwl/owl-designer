package house.owl.nyx.personal;

import java.time.LocalDateTime;

import house.owl.nyx.brain.PhoneRules;

/** The same "now" the rules use, so an exam's day holds all the way through. */
final class PhoneClock {
    private PhoneClock() {
    }

    static LocalDateTime now() {
        return PhoneRules.clock.get();
    }
}
