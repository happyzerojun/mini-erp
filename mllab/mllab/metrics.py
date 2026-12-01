import numpy as np

def mae(y, p): y, p = np.asarray(y, float), np.asarray(p, float); return float(np.mean(np.abs(y - p)))
def wape(y, p): y, p = np.asarray(y, float), np.asarray(p, float); return float(np.sum(np.abs(y - p)) / np.sum(np.abs(y)))
def bias(y, p): y, p = np.asarray(y, float), np.asarray(p, float); return float(np.sum(p - y) / np.sum(y))
