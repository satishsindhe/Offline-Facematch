import React, {forwardRef, useImperativeHandle, useRef} from 'react';
import {
  findNodeHandle,
  requireNativeComponent,
  UIManager,
  type NativeSyntheticEvent,
  type ViewProps,
} from 'react-native';
import type {
  CaptureResult,
  FaceMatchError,
  FaceState,
  LivenessAction,
  LivenessState,
} from './types';

export type FaceCameraHandle = {
  startCamera(): void;
  stopCamera(): void;
  capture(): void;
  startLiveness(actions?: LivenessAction[]): void;
};

export type FaceCameraProps = ViewProps & {
  autoStart?: boolean;
  requireLiveness?: boolean;
  autoCaptureOnLiveness?: boolean;
  /** MiniFASNetV2 REAL-class probability required to begin active liveness. */
  antiSpoofThreshold?: number;
  onFaceState?: (event: NativeSyntheticEvent<FaceState>) => void;
  onLiveness?: (event: NativeSyntheticEvent<LivenessState>) => void;
  onCapture?: (event: NativeSyntheticEvent<CaptureResult>) => void;
  onError?: (event: NativeSyntheticEvent<FaceMatchError>) => void;
  onCameraState?: (
    event: NativeSyntheticEvent<{state: 'started' | 'stopped'}>,
  ) => void;
};

const COMPONENT_NAME = 'FaceCameraView';
const NativeFaceCameraView = requireNativeComponent<FaceCameraProps>(COMPONENT_NAME);
const DEFAULT_ACTIONS: LivenessAction[] = [
  'left',
  'right',
  'up',
  'down',
  'blink',
];

export const FaceCamera = forwardRef<FaceCameraHandle, FaceCameraProps>(
  function FaceCamera(props, forwardedRef) {
    const nativeRef = useRef<React.ElementRef<typeof NativeFaceCameraView>>(null);

    const dispatch = (commandName: string, args: unknown[] = []) => {
      const handle = findNodeHandle(nativeRef.current);
      const command = UIManager.getViewManagerConfig(COMPONENT_NAME)?.Commands?.[
        commandName
      ];
      if (handle == null || command == null) {
        throw new Error(`Unable to dispatch FaceCameraView.${commandName}`);
      }
      UIManager.dispatchViewManagerCommand(handle, command, args);
    };

    useImperativeHandle(forwardedRef, () => ({
      startCamera: () => dispatch('startCamera'),
      stopCamera: () => dispatch('stopCamera'),
      capture: () => dispatch('capture'),
      startLiveness: (actions = DEFAULT_ACTIONS) =>
        dispatch('startLiveness', [actions]),
    }));

    return <NativeFaceCameraView ref={nativeRef} {...props} />;
  },
);
