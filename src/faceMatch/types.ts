export type LivenessAction =
  | 'circle'
  | 'left'
  | 'right'
  | 'up'
  | 'down'
  | 'blink';

export type MatchStatus = 'match' | 'possible_match' | 'no_match';

export type MatchResult = {
  similarityScore: number;
  status: MatchStatus;
  label: string;
  isMatch: boolean;
};

export type FaceBounds = {
  left: number;
  top: number;
  right: number;
  bottom: number;
  hasFullLandmarkSet: boolean;
};

export type DetectionResult = {
  faceCount: number;
  faces: FaceBounds[];
};

export type EmbeddingResult = {
  faceCount: number;
  embedding: number[];
};

export type FaceState = {
  hasFace: boolean;
  faceCount: number;
  hasMultipleFaces: boolean;
  isPositioned: boolean;
  isGoodPose: boolean;
  yaw: number;
  pitch: number;
  roll: number;
  leftEyeOpenProbability?: number;
  rightEyeOpenProbability?: number;
  antiSpoofStatus?: 'real' | 'spoof' | 'error';
  antiSpoofRealScore?: number;
  antiSpoofThreshold?: number;
};

export type LivenessState = {
  currentAction?: LivenessAction;
  completedActions: LivenessAction[];
  instruction: string;
  isComplete: boolean;
};

export type CaptureResult = EmbeddingResult & {
  uri: string;
  width: number;
  height: number;
};

export type FaceMatchError = {
  code: string;
  message: string;
};
