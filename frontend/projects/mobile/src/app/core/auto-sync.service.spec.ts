import { HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { jwt } from '../../../testing/fakes';
import { Options, providers, signedIn } from '../../../testing/harness';
import { AutoSyncService } from './auto-sync.service';
import { SessionService } from './session.service';
import { SyncService } from './sync.service';

describe('Moments de la synchronisation', () => {
  async function start(options: Options = {}) {
    const stores = providers({ secure: signedIn(), ...options });
    await TestBed.inject(SessionService).restore();
    const sync = TestBed.inject(SyncService);
    const all = vi.spyOn(sync, 'syncAll').mockResolvedValue();
    const one = vi.spyOn(sync, 'syncBoard').mockResolvedValue();
    const auto = TestBed.inject(AutoSyncService);
    auto.start();
    TestBed.tick();
    return { ...stores, all, auto, one };
  }

  const change = (action: () => void) => {
    action();
    TestBed.tick();
  };

  beforeEach(() => void vi.useFakeTimers());
  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('SC-MOB-041 à l’ouverture, au retour au premier plan et au retour du réseau', async () => {
    const { all, device } = await start();
    expect(all).toHaveBeenCalledTimes(1);

    change(() => device.foreground.set(false));
    expect(all).toHaveBeenCalledTimes(1);
    change(() => device.foreground.set(true));
    expect(all).toHaveBeenCalledTimes(2);

    change(() => device.online.set(false));
    expect(all).toHaveBeenCalledTimes(2);
    change(() => device.online.set(true));
    expect(all).toHaveBeenCalledTimes(3);
  });

  it('SC-MOB-041 toutes les 2 minutes au premier plan, pour le seul tableau ouvert', async () => {
    const { all, auto, device, one } = await start();
    await vi.advanceTimersByTimeAsync(600_000);
    expect(one).not.toHaveBeenCalled();

    change(() => auto.openBoard.set(4));
    expect(one).toHaveBeenLastCalledWith(4);
    one.mockClear();
    await vi.advanceTimersByTimeAsync(119_000);
    expect(one).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1_500);
    expect(one).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(120_000);
    expect(one).toHaveBeenCalledTimes(2);

    change(() => device.foreground.set(false));
    await vi.advanceTimersByTimeAsync(600_000);
    expect(one).toHaveBeenCalledTimes(2);

    change(() => auto.openBoard.set(null));
    change(() => device.foreground.set(true));
    await vi.advanceTimersByTimeAsync(600_000);
    expect(one).toHaveBeenCalledTimes(2);
    expect(all).toHaveBeenCalledTimes(2);
  });

  it('SC-MOB-041 session refusée : aucune synchronisation', async () => {
    const { all, auto, one } = await start({ secure: signedIn(jwt(-1)) });

    change(() => auto.openBoard.set(4));
    await vi.advanceTimersByTimeAsync(600_000);

    expect(all).not.toHaveBeenCalled();
    expect(one).not.toHaveBeenCalled();
    TestBed.inject(HttpTestingController).expectNone(() => true);
  });
});
