package tr.org.lider.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tr.org.lider.entities.ProfileImpl;
import tr.org.lider.repositories.ProfileRepository;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProfileServiceTest {

    @Mock
    private ProfileRepository profileRepository;

    @Mock
    private OperationLogService operationLogService;

    @InjectMocks
    private ProfileService profileService;

    @Test
    void add_NewProfile_IsSaved() {
        ProfileImpl profile = new ProfileImpl();
        when(profileRepository.save(profile)).thenReturn(profile);

        assertSame(profile, profileService.add(profile));
        verify(profileRepository).save(profile);
    }

    @Test
    void add_ProfileWithId_IsRejectedAndNotSaved() {
        ProfileImpl profile = new ProfileImpl();
        profile.setId(1L);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> profileService.add(profile));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(profileRepository, operationLogService);
    }
}
