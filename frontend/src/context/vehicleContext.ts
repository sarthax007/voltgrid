import { createContext, useContext } from 'react';
import type { VehiclePreset } from '../api/types';

export interface VehicleContextValue {
  selectedVehicle: VehiclePreset | null;
  selectVehicle: (vehicle: VehiclePreset | null) => void;
  autoFilterCompatible: boolean;
  setAutoFilterCompatible: (enabled: boolean) => void;
  isModalOpen: boolean;
  openVehicleModal: () => void;
  closeVehicleModal: () => void;
}

export const VehicleContext = createContext<VehicleContextValue | null>(null);

export function useVehicle(): VehicleContextValue {
  const ctx = useContext(VehicleContext);
  if (!ctx) {
    throw new Error('useVehicle must be used inside VehicleProvider');
  }
  return ctx;
}
