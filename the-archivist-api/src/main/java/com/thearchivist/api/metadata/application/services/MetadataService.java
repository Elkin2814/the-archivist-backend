package com.thearchivist.api.metadata.application.services;

import com.thearchivist.api.metadata.domain.models.CsrDesignationInfo;
import com.thearchivist.api.metadata.domain.models.LeaderMetadataInfo;
import com.thearchivist.api.metadata.domain.models.MapInfo;
import com.thearchivist.api.metadata.domain.models.NamedObject;
import com.thearchivist.api.metadata.domain.models.ObjectKind;
import com.thearchivist.api.metadata.domain.models.PlaylistInfo;
import com.thearchivist.api.metadata.domain.models.SeasonInfo;
import com.thearchivist.api.metadata.domain.ports.in.GetMetadataUseCase;
import com.thearchivist.api.metadata.domain.ports.in.GetObjectNamesUseCase;
import com.thearchivist.api.metadata.domain.ports.in.SyncMetadataUseCase;
import com.thearchivist.api.metadata.domain.ports.out.HaloMetadataClientPort;
import com.thearchivist.api.metadata.domain.ports.out.MetadataRepositoryPort;
import com.thearchivist.api.player.domain.exceptions.HaloApiUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/*
* En este servicio eestará la información de cada dato perteneciente al   lore del videojuego
* como nombres del lider, mapas, eventos, poders,   tipos de juego,  etc
* */
@Service
public class MetadataService implements GetMetadataUseCase, SyncMetadataUseCase, GetObjectNamesUseCase {

    private static final Logger log = LoggerFactory.getLogger(MetadataService.class);

    private final HaloMetadataClientPort haloClient;
    private final MetadataRepositoryPort repository;

    public MetadataService(HaloMetadataClientPort haloClient, MetadataRepositoryPort repository) {
        this.haloClient = haloClient;
        this.repository = repository;
    }

    @Override
    public int sync() {
        List<LeaderMetadataInfo> leaders = haloClient.fetchLeaders();
        List<MapInfo> maps = haloClient.fetchMaps();
        List<PlaylistInfo> playlists = haloClient.fetchPlaylists();
        List<SeasonInfo> seasons = haloClient.fetchSeasons();
        List<CsrDesignationInfo> designations = haloClient.fetchCsrDesignations();

        repository.saveLeaders(leaders);
        repository.saveMaps(maps);
        repository.savePlaylists(playlists);
        repository.saveSeasons(seasons);
        repository.saveCsrDesignations(designations);

        int total = leaders.size() + maps.size() + playlists.size() + seasons.size() + designations.size();
        log.info("Metadata sincronizada: {} líderes, {} mapas, {} playlists, {} temporadas, {} rangos CSR",
                leaders.size(), maps.size(), playlists.size(), seasons.size(), designations.size());
        return total;
    }

    @Override
    public void syncIfStale(int maxAgeDays) {
        Optional<Instant> oldest = repository.oldestSync();
        boolean stale = oldest.isEmpty()
                || oldest.get().isBefore(Instant.now().minus(Duration.ofDays(maxAgeDays)));
        if (stale) {
            sync();
        } else {
            log.info("Metadata al día (última sincronización: {}); no se vuelve a descargar", oldest.get());
        }
    }

    @Override
    public void syncNamesIfStale(int maxAgeDays) {
        for (ObjectKind kind : ObjectKind.values()) {
            try {
                if (!needsNames(repository.lastNamesSync(kind), maxAgeDays)) continue;
                List<NamedObject> items = haloClient.fetchNamedObjects(kind);
                if (!items.isEmpty()) repository.saveNamedObjects(kind, items);
                repository.recordNamesSync(kind, items.size());
                log.info("Nombres de {} sincronizados: {}", kind, items.size());
            } catch (HaloApiUnavailableException e) {
                // Sin llave, sin red o API caída: no se anota el intento y se reintenta en el próximo arranque.
                log.warn("No se pudieron sincronizar los nombres de {}: {}", kind, e.getMessage());
                return;
            } catch (RuntimeException e) {
                log.warn("No se pudieron sincronizar los nombres de {}: {}", kind, e.getMessage());
            }
        }
    }

    private static boolean needsNames(Optional<MetadataRepositoryPort.NamesSync> last, int maxAgeDays) {
        if (last.isEmpty()) return true;
        Duration age = Duration.between(last.get().attemptedAt(), Instant.now());
        // Lo que llegó vacío (otro formato, recurso sin datos) se reintenta pasado un día; lo demás, cada maxAgeDays.
        return last.get().itemCount() == 0 ? age.compareTo(Duration.ofDays(1)) > 0
                : age.compareTo(Duration.ofDays(maxAgeDays)) > 0;
    }

    @Override
    public Map<String, String> names(ObjectKind kind, Collection<String> keys) {
        Collection<String> lower = keys.stream().filter(k -> k != null && !k.isBlank())
                .map(k -> k.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        return repository.findNames(kind, lower);
    }

    @Override
    public Map<String, String> images(ObjectKind kind, Collection<String> keys) {
        Collection<String> lower = keys.stream().filter(k -> k != null && !k.isBlank())
                .map(k -> k.trim().toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        return repository.findImages(kind, lower);
    }

    @Override
    public List<LeaderMetadataInfo> getLeaders() {
        return repository.findLeaders();
    }

    @Override
    public List<MapInfo> getMaps() {
        return repository.findMaps();
    }

    @Override
    public List<PlaylistInfo> getPlaylists() {
        return repository.findPlaylists();
    }

    @Override
    public List<SeasonInfo> getSeasons() {
        return repository.findSeasons();
    }

    @Override
    public List<CsrDesignationInfo> getCsrDesignations() {
        return repository.findCsrDesignations();
    }
}
