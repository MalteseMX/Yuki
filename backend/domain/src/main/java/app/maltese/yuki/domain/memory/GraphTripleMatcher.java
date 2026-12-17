package app.maltese.yuki.domain.memory;

import app.maltese.yuki.domain.shared.DomainPreconditions;

public record GraphTripleMatcher(
        String subject,
        String predicate,
        String object
) {

    public GraphTripleMatcher {
        DomainPreconditions.requireNonBlank(subject, "subject");
        DomainPreconditions.requireNonBlank(predicate, "predicate");
        DomainPreconditions.requireNonBlank(object, "object");
        subject = subject.trim();
        predicate = predicate.trim();
        object = object.trim();
    }
}
