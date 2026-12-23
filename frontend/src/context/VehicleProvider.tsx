import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import type { VehiclePreset } from '../api/types';
import { EV_GARAGE_VEHICLES } from '../data/evVehicles';
import { VehicleContext } from './vehicleContext';

const VEHICLE_STORAGE_KEY = 'voltgrid.selected_vehicle_id';
const COMPAT_STORAGE_KEY = 'voltgrid.auto_filter_compatible';

function loadInitialVehicle(): VehiclePreset | null {
  try {
    const savedId = window.localStorage.getItem(VEHICLE_STORAGE_KEY);
    if (savedId === '__none__') {
      return null;
    }
    if (savedId) {
      const matched = EV_GARAGE_VEHICLES.find((v) => v.id === savedId);
      if (matched) {
        return matched;
      }
    }
  } catch {
    // Ignore storage read errors in restricted environments
  }
  return EV_GARAGE_VEHICLES[0];
}

function loadInitialCompatibleFlag(): boolean {
  try {
    return window.localStorage.getItem(COMPAT_STORAGE_KEY) === 'true';
  } catch {
    return false;
  }
}

export function VehicleProvider({ children }: { children: ReactNode }) {
  const [selectedVehicle, setSelectedVehicle] = useState<VehiclePreset | null>(loadInitialVehicle);
  const [autoFilterCompatible, setAutoFilterCompatibleState] =
    useState<boolean>(loadInitialCompatibleFlag);
  const [isModalOpen, setIsModalOpen] = useState<boolean>(false);

  useEffect(() => {
    if (typeof document !== 'undefined') {
      document.documentElement.setAttribute('data-theme', 'light');
    }
  }, []);

  const selectVehicle = useCallback((vehicle: VehiclePreset | null) => {
    setSelectedVehicle(vehicle);
    try {
      window.localStorage.setItem(VEHICLE_STORAGE_KEY, vehicle ? vehicle.id : '__none__');
    } catch {
      // Ignore storage write errors
    }
  }, []);

  const setAutoFilterCompatible = useCallback((enabled: boolean) => {
    setAutoFilterCompatibleState(enabled);
    try {
      window.localStorage.setItem(COMPAT_STORAGE_KEY, String(enabled));
    } catch {
      // Ignore storage write errors
    }
  }, []);

  const openVehicleModal = useCallback(() => setIsModalOpen(true), []);
  const closeVehicleModal = useCallback(() => setIsModalOpen(false), []);

  const value = useMemo(
    () => ({
      selectedVehicle,
      selectVehicle,
      autoFilterCompatible,
      setAutoFilterCompatible,
      isModalOpen,
      openVehicleModal,
      closeVehicleModal,
    }),
    [
      selectedVehicle,
      selectVehicle,
      autoFilterCompatible,
      setAutoFilterCompatible,
      isModalOpen,
      openVehicleModal,
      closeVehicleModal,
    ],
  );

  return <VehicleContext.Provider value={value}>{children}</VehicleContext.Provider>;
}
