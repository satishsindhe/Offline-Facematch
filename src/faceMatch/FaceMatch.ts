import {NativeModules, Platform} from 'react-native';
import type {
  DetectionResult,
  EmbeddingResult,
  MatchResult,
} from './types';

type NativeFaceMatchModule = {
  isModelReady(): Promise<boolean>;
  pickImage(): Promise<string | null>;
  detectFaces(uri: string): Promise<DetectionResult>;
  generateEmbedding(uri: string): Promise<EmbeddingResult>;
  generateReferenceEmbedding(uri: string): Promise<EmbeddingResult>;
  compareFaces(referenceUri: string, selfieUri: string): Promise<MatchResult>;
  compareFacesWithThreshold(
    referenceUri: string,
    selfieUri: string,
    antiSpoofThreshold: number,
  ): Promise<MatchResult>;
  compareEmbeddings(first: number[], second: number[]): Promise<MatchResult>;
  discardCapture(uri: string): Promise<boolean>;
};

const LINKING_ERROR =
  `The FaceMatch native Android library is not linked. Rebuild the ${Platform.OS} app ` +
  'after registering FaceMatchPackage.';

function nativeModule(): NativeFaceMatchModule {
  const module = NativeModules.FaceMatch as NativeFaceMatchModule | undefined;
  if (!module) {
    throw new Error(LINKING_ERROR);
  }
  return module;
}

/** Typed, reusable facade over the Android native bridge. */
export const FaceMatch = {
  isAvailable: Platform.OS === 'android' && NativeModules.FaceMatch != null,
  isModelReady: async () => nativeModule().isModelReady(),
  pickImage: async () => nativeModule().pickImage(),
  detectFaces: async (uri: string) => nativeModule().detectFaces(uri),
  generateEmbedding: async (uri: string) => nativeModule().generateEmbedding(uri),
  generateReferenceEmbedding: async (uri: string) =>
    nativeModule().generateReferenceEmbedding(uri),
  compareFaces: async (
    referenceUri: string,
    selfieUri: string,
    options?: {antiSpoofThreshold?: number},
  ) => {
    const threshold = options?.antiSpoofThreshold;
    return threshold == null
      ? nativeModule().compareFaces(referenceUri, selfieUri)
      : nativeModule().compareFacesWithThreshold(
          referenceUri,
          selfieUri,
          threshold,
        );
  },
  compareEmbeddings: async (first: number[], second: number[]) =>
    nativeModule().compareEmbeddings(first, second),
  discardCapture: async (uri: string) => nativeModule().discardCapture(uri),
};
