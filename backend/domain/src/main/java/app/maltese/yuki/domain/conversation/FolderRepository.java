package app.maltese.yuki.domain.conversation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FolderRepository {

    Folder create(NewFolder folder);

    Optional<Folder> findById(UUID userId, UUID folderId);

    List<Folder> listByUser(UUID userId);

    Optional<Folder> update(UUID userId, UUID folderId, String name, String icon, Integer sortOrder);

    boolean softDelete(UUID userId, UUID folderId);
}
